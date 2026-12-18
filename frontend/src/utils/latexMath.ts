/**
 * 轻量同步 LaTeX → 原生 MathML 转换器。
 *
 * <p>Electron/Chromium 原生支持 MathML，无需额外字体包或异步加载，
 * 保证与 `codeHighlight.ts` 一致的同步渲染路径，不打断流式逐字显现。</p>
 */

const GREEK_AND_SYMBOLS: Record<string, string> = {
  alpha: 'α', beta: 'β', gamma: 'γ', delta: 'δ', epsilon: 'ε', varepsilon: 'ε',
  zeta: 'ζ', eta: 'η', theta: 'θ', lambda: 'λ', mu: 'μ', nu: 'ν', xi: 'ξ',
  pi: 'π', rho: 'ρ', sigma: 'σ', tau: 'τ', phi: 'φ', varphi: 'φ', chi: 'χ',
  psi: 'ψ', omega: 'ω',
  Gamma: 'Γ', Delta: 'Δ', Theta: 'Θ', Lambda: 'Λ', Xi: 'Ξ', Pi: 'Π',
  Sigma: 'Σ', Phi: 'Φ', Psi: 'Ψ', Omega: 'Ω',
  cdot: '⋅', times: '×', div: '÷', pm: '±', mp: '∓',
  le: '≤', leq: '≤', ge: '≥', geq: '≥', ne: '≠', neq: '≠', approx: '≈', equiv: '≡',
  to: '→', rightarrow: '→', leftarrow: '←', Rightarrow: '⇒', Leftarrow: '⇐',
  infty: '∞', partial: '∂', nabla: '∇', forall: '∀', exists: '∃',
  in: '∈', notin: '∉', subset: '⊂', subseteq: '⊆', cup: '∪', cap: '∩',
  ldots: '…', cdots: '⋯',
  sum: '∑', prod: '∏', int: '∫',
};

const OPERATORS_AS_FUNCTION = new Set(['log', 'ln', 'exp', 'sin', 'cos', 'tan', 'lim', 'max', 'min', 'arg', 'sup', 'inf']);
const TEXT_COMMANDS = new Set(['text', 'mathrm', 'textrm', 'operatorname', 'mathbf', 'mathit']);
const BIG_OPERATORS = new Set(['sum', 'prod', 'int', 'lim']);

function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

class LatexParser {
  private readonly src: string;
  private pos = 0;

  constructor(src: string) {
    this.src = src;
  }

  parse(): string {
    return this.parseSequence(false);
  }

  private skipSpaces(): void {
    while (this.pos < this.src.length && /\s/.test(this.src[this.pos]!)) {
      this.pos += 1;
    }
  }

  private parseSequence(stopAtBrace: boolean): string {
    const parts: string[] = [];
    while (this.pos < this.src.length) {
      this.skipSpaces();
      if (this.pos >= this.src.length) break;
      const ch = this.src[this.pos]!;
      if (stopAtBrace && ch === '}') {
        this.pos += 1;
        break;
      }
      parts.push(this.parseScriptedAtom());
    }
    return parts.join('');
  }

  private parseScriptedAtom(): string {
    const {xml, isBigOp} = this.parseAtom();
    let sub: string | null = null;
    let sup: string | null = null;

    while (this.pos < this.src.length) {
      this.skipSpaces();
      const ch = this.src[this.pos];
      if (ch === '_') {
        this.pos += 1;
        sub = this.parseGroupOrAtom();
      } else if (ch === '^') {
        this.pos += 1;
        sup = this.parseGroupOrAtom();
      } else {
        break;
      }
    }

    if (sub && sup) {
      return isBigOp
        ? `<munderover>${xml}${sub}${sup}</munderover>`
        : `<msubsup>${xml}${sub}${sup}</msubsup>`;
    }
    if (sub) return isBigOp ? `<munder>${xml}${sub}</munder>` : `<msub>${xml}${sub}</msub>`;
    if (sup) return isBigOp ? `<mover>${xml}${sup}</mover>` : `<msup>${xml}${sup}</msup>`;
    return xml;
  }

  private parseGroupOrAtom(): string {
    this.skipSpaces();
    if (this.src[this.pos] === '{') {
      this.pos += 1;
      return `<mrow>${this.parseSequence(true)}</mrow>`;
    }
    return this.parseAtom().xml;
  }

  private parseRawBracedText(): string {
    this.skipSpaces();
    if (this.src[this.pos] !== '{') return this.src[this.pos++] ?? '';
    this.pos += 1;
    let depth = 1;
    let out = '';
    while (this.pos < this.src.length && depth > 0) {
      const ch = this.src[this.pos++]!;
      if (ch === '{') depth += 1;
      else if (ch === '}') depth -= 1;
      if (depth > 0) out += ch;
    }
    return out;
  }

  private parseAtom(): {xml: string; isBigOp: boolean} {
    this.skipSpaces();
    if (this.pos >= this.src.length) return {xml: '', isBigOp: false};
    const ch = this.src[this.pos]!;

    if (ch === '{') {
      this.pos += 1;
      return {xml: `<mrow>${this.parseSequence(true)}</mrow>`, isBigOp: false};
    }

    if (ch === '\\') {
      return this.parseCommand();
    }

    if (/[0-9]/.test(ch)) {
      const start = this.pos;
      while (this.pos < this.src.length && /[0-9.]/.test(this.src[this.pos]!)) this.pos += 1;
      return {xml: `<mn>${escapeXml(this.src.slice(start, this.pos))}</mn>`, isBigOp: false};
    }

    if (/[a-zA-Z]/.test(ch)) {
      this.pos += 1;
      return {xml: `<mi>${escapeXml(ch)}</mi>`, isBigOp: false};
    }

    this.pos += 1;
    return {xml: `<mo>${escapeXml(ch)}</mo>`, isBigOp: false};
  }

  private parseCommand(): {xml: string; isBigOp: boolean} {
    this.pos += 1;
    if (this.pos >= this.src.length) return {xml: '', isBigOp: false};

    if (!/[a-zA-Z]/.test(this.src[this.pos]!)) {
      const sym = this.src[this.pos++]!;
      return {xml: `<mo>${escapeXml(sym)}</mo>`, isBigOp: false};
    }

    const start = this.pos;
    while (this.pos < this.src.length && /[a-zA-Z]/.test(this.src[this.pos]!)) this.pos += 1;
    const cmd = this.src.slice(start, this.pos);

    if (cmd === 'frac' || cmd === 'dfrac' || cmd === 'tfrac') {
      const num = this.parseGroupOrAtom();
      const den = this.parseGroupOrAtom();
      return {xml: `<mfrac>${num}${den}</mfrac>`, isBigOp: false};
    }
    if (cmd === 'sqrt') {
      const body = this.parseGroupOrAtom();
      return {xml: `<msqrt>${body}</msqrt>`, isBigOp: false};
    }
    if (TEXT_COMMANDS.has(cmd)) {
      const text = this.parseRawBracedText();
      return {xml: `<mtext>${escapeXml(text)}</mtext>`, isBigOp: false};
    }
    if (cmd === 'left' || cmd === 'right') {
      this.skipSpaces();
      const delim = this.src[this.pos++] ?? '';
      return {xml: delim === '.' ? '' : `<mo>${escapeXml(delim)}</mo>`, isBigOp: false};
    }
    if (OPERATORS_AS_FUNCTION.has(cmd)) {
      return {xml: `<mi>${escapeXml(cmd)}</mi>`, isBigOp: BIG_OPERATORS.has(cmd)};
    }
    const mapped = GREEK_AND_SYMBOLS[cmd];
    if (mapped) {
      const tag = BIG_OPERATORS.has(cmd) || /[⋅×÷±∓≤≥≠≈≡→←⇒⇐∂∇∀∃∈∉⊂⊆∪∩…⋯∑∏∫]/.test(mapped) ? 'mo' : 'mi';
      return {xml: `<${tag}>${escapeXml(mapped)}</${tag}>`, isBigOp: BIG_OPERATORS.has(cmd)};
    }
    return {xml: `<mi>${escapeXml(cmd)}</mi>`, isBigOp: false};
  }
}

/**
 * 将 LaTeX 源码同步渲染为原生 MathML 片段。
 */
export function renderLatexToMathml(latex: string, displayMode: boolean): string {
  const inner = new LatexParser(latex.trim()).parse();
  const displayAttr = displayMode ? ' display="block"' : '';
  return `<math${displayAttr}><mrow>${inner}</mrow></math>`;
}
