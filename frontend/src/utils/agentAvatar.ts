/**
 * 子代理头像兜底：子会话没有头像字段，统一按名字生成「首字符 + 稳定底色」头像。
 *
 * <p>首字符：去除首尾空白后取第一个字符；中文取第一个字，英文/字符串取第一个字符大写，
 * 空名字退化成 `?`。</p>
 *
 * <p>底色由名字哈希取模选出，同一个名字每次渲染颜色不变。白字在明暗两套主题下都可读，
 * 所以底色不走主题令牌 —— 头像色是身份标识，不该随换肤变化。</p>
 */

/** 头像底色盘：中高饱和，白字可读 */
const AVATAR_COLORS = [
  '#4f46e5',
  '#0284c7',
  '#0d9488',
  '#059669',
  '#d97706',
  '#ea580c',
  '#e11d48',
  '#7c3aed',
];

/** 名字 → 头像首字符（中文取第一个字，英文/字符串取第一个字符大写） */
export const agentAvatarLetter = (name: string): string => {
  const first = Array.from((name ?? '').trim())[0];
  if (!first) return '?';
  return first.toUpperCase();
};

/** 名字 → 头像底色（同一名字恒定，纯展示用哈希，不追求散列质量） */
export const agentAvatarColor = (name: string): string => {
  let hash = 0;
  for (const ch of name ?? '') {
    hash = (hash * 31 + (ch.codePointAt(0) ?? 0)) >>> 0;
  }
  return AVATAR_COLORS[hash % AVATAR_COLORS.length];
};
