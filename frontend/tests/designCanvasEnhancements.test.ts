import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {tmpdir} from 'node:os';
import {fileURLToPath, pathToFileURL} from 'node:url';
import {copyFileSync, mkdtempSync, rmSync} from 'node:fs';
import {after} from 'node:test';
import {effectScope, ref} from 'vue';
import * as Vue from 'vue';

/**
 * 设计画布增强能力的行为门禁。
 *
 * <p>画布已整块搬进 `plugins/design-prototype`：纯逻辑（helpers / composable）直接从**构建产物**取，
 * 插件目录没有 `node_modules`（见 plugins/README），测试侧无法单独 import 它的 TS 模块。
 * 源码级断言仍然读 `src/canvas/*` 原文，盯住接线与布局不被改坏。</p>
 */

const PLUGIN_DIR = path.resolve(process.cwd(), '../plugins/design-prototype');
const CANVAS_SRC = path.join(PLUGIN_DIR, 'src', 'canvas');
const HOST_SRC = path.resolve(process.cwd(), 'src');
const tempDirs: string[] = [];

after(() => {
  for (const dir of tempDirs) rmSync(dir, {recursive: true, force: true});
});

interface PluginRuntime {
  buildDesignAiPrompt: (input: Record<string, unknown>) => string;
  buildDesignAnimationCss: () => string;
  buildDesignCommentsAiPrompt: (input: Record<string, unknown>) => string;
  buildDesignHandoffPrompt: (input: Record<string, unknown>) => string;
  buildDesignVariantPaths: (path: string) => string[];
  buildDesignVariantsPrompt: (input: Record<string, unknown>) => string;
  DESIGN_ANIMATION_PRESETS: Array<{id: string; keyframeName: string}>;
  DESIGN_QUICK_BLOCKS: Array<{html: string}>;
  DESIGN_STARTER_TEMPLATES: Array<{id: string; fileName: string; html: string}>;
  collectDesignOutlineNodes: (root: unknown) => {nodes: Array<Record<string, unknown>>};
  extractDesignSystemTokens: (css: string) => string;
  extractElementStyleSummary: (rect: unknown, style: unknown) => Record<string, unknown>;
  formatStyleSummary: (summary: unknown) => string;
  parseDesignTweakVars: (html: string) => Array<Record<string, unknown>>;
  resolveAnimationCssValue: (id: string, duration: number) => string;
  resolveElementBreadcrumb: (el: unknown) => Array<{label: string; depth: number}>;
  resolveElementLabel: (el: unknown) => string;
  resolveElementSelector: (el: unknown) => string;
  buildDesignDocumentPath: (fileName: string) => string;
  DESIGN_DOCUMENT_DIR: string;
  useDesignDocument: (options: Record<string, unknown>) => Record<string, any>;
  useDesignVersions: () => Record<string, any>;
  computeDesignVersionDiff: (before: string, after: string) => Record<string, number>;
  useDesignComments: () => Record<string, any>;
}

let runtimePromise: Promise<PluginRuntime> | undefined;

/** 产物按 .mjs 复制一份再导入（仓库没有 `"type": "module"`），并照宿主顺序铺好 LingXi 全局桩。 */
async function pluginRuntime(): Promise<PluginRuntime> {
  if (runtimePromise) return runtimePromise;
  runtimePromise = (async () => {
    (globalThis as unknown as {LingXi: unknown}).LingXi = {
      vue: Vue,
      components: {LxSelect: {name: 'LxSelectStub'}},
      i18n: {t: (key: string) => key},
    };
    const dir = mkdtempSync(path.join(tmpdir(), 'lx-design-canvas-'));
    tempDirs.push(dir);
    const target = path.join(dir, 'index.mjs');
    copyFileSync(path.join(PLUGIN_DIR, 'dist', 'index.js'), target);
    return (await import(pathToFileURL(target).href)) as unknown as PluginRuntime;
  })();
  return runtimePromise;
}

const readCanvas = (file: string): string => fs.readFileSync(path.join(CANVAS_SRC, file), 'utf8');
const readPlugin = (rel: string): string => fs.readFileSync(path.join(PLUGIN_DIR, 'src', rel), 'utf8');
const readHost = (rel: string): string => fs.readFileSync(path.join(HOST_SRC, rel), 'utf8');

test('预设模板列表包含 4 套独立模板且 HTML 完整', async () => {
  const {DESIGN_STARTER_TEMPLATES} = await pluginRuntime();
  assert.equal(DESIGN_STARTER_TEMPLATES.length, 4);
  const ids = new Set(DESIGN_STARTER_TEMPLATES.map(item => item.id));
  assert.equal(ids.size, 4);
  for (const tpl of DESIGN_STARTER_TEMPLATES) {
    assert.ok(tpl.fileName.endsWith('.html'));
    assert.match(tpl.html, /<!DOCTYPE html>/i);
    assert.match(tpl.html, /<body>[\s\S]*<\/body>/i);
  }
});

test('快速插入组件库包含常用模块且片段非空', async () => {
  const {DESIGN_QUICK_BLOCKS} = await pluginRuntime();
  assert.ok(DESIGN_QUICK_BLOCKS.length >= 4);
  for (const block of DESIGN_QUICK_BLOCKS) {
    assert.ok(block.html.trim().startsWith('<'));
  }
});

test('元素标签、选择器与 DOM 面包屑解析忽略 moveable 辅助类名', async () => {
  const {resolveElementLabel, resolveElementSelector, resolveElementBreadcrumb} = await pluginRuntime();
  const bodyNode: Record<string, unknown> = {tagName: 'BODY'};
  const sectionNode: Record<string, unknown> = {
    tagName: 'SECTION',
    className: 'hero moveable-dragging',
    parentElement: bodyNode,
  };
  const buttonNode: Record<string, unknown> = {
    tagName: 'BUTTON',
    className: 'btn-primary moveable-target',
    getAttribute: (name: string) => (name === 'data-label' ? '主行动按钮' : null),
    parentElement: sectionNode,
  };

  assert.equal(resolveElementLabel(buttonNode), '主行动按钮');
  assert.equal(resolveElementLabel(sectionNode), 'section.hero');
  assert.equal(resolveElementSelector(buttonNode), 'body > section.hero > button.btn-primary');

  const chain = resolveElementBreadcrumb(buttonNode);
  assert.deepEqual(chain.map(node => node.label), ['body', 'section.hero', '主行动按钮']);
  assert.deepEqual(chain.map(node => node.depth), [0, 1, 2]);
});

test('AI 协同设计提示词构建：选中组件优先输出选择器与局部 HTML，长代码安全截断', async () => {
  const {buildDesignAiPrompt} = await pluginRuntime();
  const prompt = buildDesignAiPrompt({
    instruction: '把主按钮改成胶囊圆角并增强对比度',
    fileName: 'landing-prototype.html',
    selector: 'body > section.hero > button.btn-primary',
    elementHtml: '<button class="btn-primary">立即开始</button>',
    fullHtml: '<html><body>ignored</body></html>',
  });

  assert.match(prompt, /landing-prototype\.html/);
  assert.match(prompt, /body > section\.hero > button\.btn-primary/);
  assert.match(prompt, /把主按钮改成胶囊圆角并增强对比度/);
  assert.match(prompt, /<button class="btn-primary">立即开始<\/button>/);
  assert.doesNotMatch(prompt, /ignored/);

  const hugeHtml = `<div>${'a'.repeat(4000)}</div>`;
  const canvasPrompt = buildDesignAiPrompt({instruction: '整体改为双栏结构', fullHtml: hugeHtml});
  assert.match(canvasPrompt, /truncated \(4011 chars total\)/);
});

test('画布 -> 常驻层 -> ChatView 对话桥接完整接线（画布不再由宿主面板渲染）', () => {
  const designCode = readCanvas('DesignCanvasPreview.vue');
  const layerCode = readPlugin('DesignCanvasLayer.vue');
  const panelCode = readHost('components/chat/FilePreviewPanel.vue');
  const chatCode = readHost('views/chat/ChatView.vue');

  assert.match(designCode, /emit\('sendToChat'/);
  assert.match(designCode, /key === 'textAlign'/);
  assert.match(designCode, /duplicateSelectedElement/);
  assert.match(designCode, /toggleCodeView/);
  assert.match(designCode, /\$style\.fontSizeInput/);
  assert.match(designCode, /<LxSelect\b/);
  assert.doesNotMatch(designCode, /<select\b/, '动画下拉框应统一使用全局 LxSelect 组件');
  assert.match(designCode, /applyAnimationPreset/);
  assert.match(designCode, /replaySelectedAnimation/);
  assert.doesNotMatch(designCode, /instanceof\s+HTMLElement/, 'iframe 跨 realm 元素禁止使用 instanceof HTMLElement');

  // 跨标签保活靠常驻层：画布自己的 sendToChat 由层转成宿主面板动作
  assert.match(layerCode, /@sendToChat="handleSendToChat"/);
  assert.match(layerCode, /props\.actions\.sendToChat\(payload\)/);
  assert.match(layerCode, /:sessionId="props\.sessionId"/);
  assert.match(panelCode, /<SlotOutlet name="preview\.panel\.overlay"/);
  assert.match(chatCode, /@sendToChat="handleDesignSendToChat"/);

  const sendCalls = designCode.match(/emit\('sendToChat',\s*\{[^}]+\}\)/g) ?? [];
  assert.equal(sendCalls.length, 4, 'DesignCanvasPreview 应有 4 处 AI 协同发送调用');
  for (const call of sendCalls) {
    assert.match(call, /autoSend:\s*true/, `所有画布 sendToChat 必须自动发送: ${call}`);
  }
  // 发送意图升级为 ChatMode 三态（ask/plan/...），不再传布尔 `chatMode.value === 'plan'`。
  assert.match(chatCode, /if\s*\(payload\.autoSend\)\s*\{[\s\S]*?handleSendMessage\(prompt,\s*chatMode\.value,\s*null,\s*null,\s*images\)/);
  assert.match(chatCode, /inputAreaRef\.value\?\.setInputText\(payload\.prompt\)/);
});

test('内置过渡动画预设、keyframes 生成与 CSS 值解析', async () => {
  const {DESIGN_ANIMATION_PRESETS, buildDesignAnimationCss, resolveAnimationCssValue} = await pluginRuntime();
  const ids = DESIGN_ANIMATION_PRESETS.map(item => item.id);
  for (const required of ['none', 'fade-in', 'fade-in-out', 'zoom-in', 'zoom-out', 'drawer-left', 'drawer-right', 'drawer-top', 'drawer-bottom', 'bounce-in']) {
    assert.ok(ids.includes(required), `缺少内置动画预设: ${required}`);
  }

  const css = buildDesignAnimationCss();
  for (const preset of DESIGN_ANIMATION_PRESETS) {
    if (preset.id === 'none') continue;
    assert.match(css, new RegExp(`@keyframes\\s+${preset.keyframeName}\\b`), `缺少 @keyframes ${preset.keyframeName}`);
  }

  assert.equal(resolveAnimationCssValue('none', 400), 'none');
  assert.match(resolveAnimationCssValue('drawer-left', 50), /^lx-drawer-left 100ms /);
  assert.match(resolveAnimationCssValue('fade-in-out', 700), /^lx-fade-in-out 700ms .* 1 backwards$/);
});

test('设计原型文件绑定路径生成与 AI 闭环提示词（携带 filePath 不再贴整页 HTML）', async () => {
  const {buildDesignDocumentPath, DESIGN_DOCUMENT_DIR, buildDesignAiPrompt} = await pluginRuntime();
  assert.equal(buildDesignDocumentPath('landing-page.html'), `${DESIGN_DOCUMENT_DIR}landing-page.html`);
  assert.equal(buildDesignDocumentPath('产品着陆页.htm'), `${DESIGN_DOCUMENT_DIR}产品着陆页.html`);
  assert.equal(buildDesignDocumentPath('my app / v1?.html'), `${DESIGN_DOCUMENT_DIR}my-app-v1-.html`);
  assert.equal(buildDesignDocumentPath('...'), `${DESIGN_DOCUMENT_DIR}design-prototype.html`);

  const filePrompt = buildDesignAiPrompt({
    instruction: '将主标题改得更有冲击力',
    fileName: 'landing-page.html',
    filePath: '.lingxi/design/landing-page.html',
    selector: 'body > h1.title',
    elementHtml: '<h1 class="title">欢迎使用</h1>',
  });
  assert.match(filePrompt, /\.lingxi\/design\/landing-page\.html/);
  assert.match(filePrompt, /画布会在文件写入后自动刷新/);
  assert.match(filePrompt, /body > h1\.title/);

  const designCode = readCanvas('DesignCanvasPreview.vue');
  const chatCode = readHost('views/chat/ChatView.vue');
  assert.match(designCode, /useDesignDocument\(/);
  assert.match(designCode, /saveDesignDocument/);
  assert.match(designCode, /sessionId\?:\s*string \| number \| null/);
  assert.match(chatCode, /:sessionId="localActiveId"/);
});

test('版本历史管理：去重记录、数量上限、差异计算与回退接线', async () => {
  const {useDesignVersions, computeDesignVersionDiff} = await pluginRuntime();
  const {versions, recordVersion, clearVersions} = useDesignVersions();
  const v1 = recordVersion('<div>v1</div>', 'initial');
  assert.ok(v1);
  // 连续相同内容不重复入栈
  const dup = recordVersion('<div>v1</div>', 'manual');
  assert.equal(dup?.id, v1.id);
  assert.equal(versions.value.length, 1);

  const v2 = recordVersion('<div>v1</div>\n<p>v2</p>', 'ai');
  assert.ok(v2);
  assert.equal(versions.value.length, 2);
  assert.equal(versions.value[0]?.source, 'ai');

  const diff = computeDesignVersionDiff(v1.html, v2.html);
  assert.equal(diff.added, 1);
  assert.equal(diff.removed, 0);

  // 上限：超出后丢最旧的
  for (let i = 0; i < 40; i += 1) recordVersion(`<div>v${i}</div>`, 'manual');
  assert.ok(versions.value.length <= 30, '版本历史必须限长，不能无限累积');
  clearVersions();
  assert.equal(versions.value.length, 0);

  const designCode = readCanvas('DesignCanvasPreview.vue');
  assert.match(designCode, /<DesignVersionPanel\b/);
  assert.match(designCode, /<DesignCommentLayer\b/);
  assert.match(designCode, /submitAllCommentsToAi/);
  assert.match(designCode, /restoreVersion/);
});

test('批注管理：定位、批量生成提示词与AI回填后清理', async () => {
  const {useDesignComments, buildDesignCommentsAiPrompt} = await pluginRuntime();
  const {comments, unresolvedComments, addComment, toggleResolve, removeComment, resolveAll} = useDesignComments();
  const c1 = addComment('body > h1', 'h1', '标题要更大');
  const c2 = addComment('body > p', 'p', '行距太挤');
  assert.equal(comments.value.length, 2);
  assert.equal(unresolvedComments.value.length, 2);

  const batchPrompt = buildDesignCommentsAiPrompt({
    fileName: 'landing.html',
    filePath: '.lingxi/design/landing.html',
    comments: unresolvedComments.value,
  });
  assert.match(batchPrompt, /标题要更大/);
  assert.match(batchPrompt, /行距太挤/);

  toggleResolve(c1.id);
  assert.equal(unresolvedComments.value.length, 1);
  const singlePrompt = buildDesignCommentsAiPrompt({
    fileName: 'landing.html',
    comments: [c1],
  });
  assert.doesNotMatch(singlePrompt, /增大按钮内边距/);

  resolveAll();
  assert.equal(unresolvedComments.value.length, 0);
  removeComment(c2.id);
  assert.equal(comments.value.length, 1);
});

test('第三期：实时调参解析、设计令牌注入、多方案路径与代码交接提示词', async () => {
  const {
    parseDesignTweakVars,
    extractDesignSystemTokens,
    buildDesignAiPrompt,
    buildDesignVariantPaths,
    buildDesignVariantsPrompt,
    buildDesignHandoffPrompt,
  } = await pluginRuntime();
  const html = `
    <style>
      :root {
        --lx-tweak-primary: #2563eb;
        --lx-tweak-radius: 12px;
        --lx-tweak-font: "Inter", sans-serif;
        --lx-tweak-primary: #0f766e;
      }
    </style>
  `;
  const vars = parseDesignTweakVars(html);
  assert.equal(vars.length, 3);
  assert.equal(vars[0]?.kind, 'color');
  assert.equal(vars[0]?.value, '#0f766e');
  assert.equal(vars[1]?.kind, 'length');
  assert.equal(vars[1]?.numericValue, 12);
  assert.equal(vars[1]?.unit, 'px');
  assert.equal(vars[2]?.kind, 'text');

  const tokens = extractDesignSystemTokens('/* comment */\n:root {\n  --lx-canvas: #000000;\n  --lx-text-primary: #ffffff;\n  color: red;\n}');
  assert.equal(tokens, '--lx-canvas: #000000;\n--lx-text-primary: #ffffff;');

  const promptWithTokens = buildDesignAiPrompt({
    instruction: '统一按钮圆角',
    filePath: '.lingxi/design/app.html',
    designTokens: tokens,
  });
  assert.match(promptWithTokens, /设计系统规范/);
  assert.match(promptWithTokens, /--lx-canvas: #000000;/);

  const variantPaths = buildDesignVariantPaths('.lingxi/design/landing.html');
  assert.deepEqual(variantPaths, [
    '.lingxi/design/landing-v1.html',
    '.lingxi/design/landing-v2.html',
    '.lingxi/design/landing-v3.html',
  ]);

  const variantsPrompt = buildDesignVariantsPrompt({
    fileName: 'landing.html',
    filePath: '.lingxi/design/landing.html',
    variantPaths,
    instruction: '极简科技风',
  });
  assert.match(variantsPrompt, /landing-v1\.html/);
  assert.match(variantsPrompt, /landing-v3\.html/);
  assert.match(variantsPrompt, /--lx-tweak-\*/);

  const handoffPrompt = buildDesignHandoffPrompt({
    fileName: 'landing.html',
    filePath: '.lingxi/design/landing.html',
    framework: 'vue',
  });
  assert.match(handoffPrompt, /Vue 3/);
  assert.match(handoffPrompt, /\.lingxi\/design\/landing\.html/);

  const designCode = readCanvas('DesignCanvasPreview.vue');
  assert.match(designCode, /<DesignTweakPanel\b/);
  assert.match(designCode, /<DesignVariantsModal\b/);
  assert.match(designCode, /exportPng/);
  assert.match(designCode, /exportPdf/);
  assert.match(designCode, /handoffToCode/);
});

test('Design 发给 AI 附带计算布局/样式摘要与画布截图接线', async () => {
  const {extractElementStyleSummary, formatStyleSummary, buildDesignAiPrompt} = await pluginRuntime();
  const summary = extractElementStyleSummary(
    {width: 320.4, height: 48.2},
    {
      display: 'flex',
      flexDirection: 'row',
      justifyContent: 'space-between',
      alignItems: 'center',
      gap: '12px',
      fontSize: '14px',
      fontWeight: '600',
      color: 'rgb(24, 24, 27)',
      backgroundColor: 'rgb(255, 255, 255)',
      borderRadius: '10px',
      padding: '8px 16px',
    },
  );
  assert.equal(summary.width, 320);
  assert.equal(summary.height, 48);
  assert.equal(summary.display, 'flex');
  assert.equal(summary.gap, '12px');

  const formatted = formatStyleSummary(summary);
  assert.match(formatted, /size=320x48px/);
  assert.match(formatted, /display=flex/);
  assert.match(formatted, /justify=space-between/);

  const prompt = buildDesignAiPrompt({
    instruction: '增大按钮间距',
    fileName: 'landing.html',
    filePath: '.lingxi/design/landing.html',
    selector: 'body > header.nav',
    styleSummary: summary,
  });
  assert.match(prompt, /当前计算布局与样式：size=320x48px/);

  const designCode = readCanvas('DesignCanvasPreview.vue');
  const chatCode = readHost('views/chat/ChatView.vue');
  assert.match(designCode, /renderCanvasSnapshotFile/);
  assert.match(designCode, /extractElementStyleSummary/);
  assert.match(chatCode, /payload\.files && payload\.files\.length > 0/);
});

test('P2 画布增强：DOM 层级树解析（忽略辅助节点）、流式布局控制与双端视口对比接线', async () => {
  const {collectDesignOutlineNodes} = await pluginRuntime();
  const body: Record<string, unknown> = {tagName: 'BODY', children: []};
  const header: Record<string, unknown> = {tagName: 'HEADER', className: 'nav', parentElement: body, children: []};
  const btn: Record<string, unknown> = {tagName: 'BUTTON', className: 'cta', parentElement: header, style: {display: 'none'}};
  const main: Record<string, unknown> = {tagName: 'MAIN', className: 'hero', parentElement: body};
  const moveableBox: Record<string, unknown> = {tagName: 'DIV', className: 'moveable-control-box', parentElement: body};
  const scriptTag: Record<string, unknown> = {tagName: 'SCRIPT', parentElement: body};
  header.children = [btn];
  body.children = [header, moveableBox, scriptTag, main];

  const {nodes} = collectDesignOutlineNodes(body);
  assert.equal(nodes.length, 3);
  assert.equal(nodes[0]?.label, 'header.nav');
  assert.equal(nodes[0]?.depth, 0);
  assert.equal(nodes[0]?.canMoveUp, false);
  assert.equal(nodes[0]?.canMoveDown, true);
  assert.equal(nodes[1]?.label, 'button.cta');
  assert.equal(nodes[1]?.depth, 1);
  assert.equal(nodes[1]?.hidden, true);
  assert.equal(nodes[2]?.label, 'main.hero');
  assert.equal(nodes[2]?.canMoveUp, true);
  assert.equal(nodes[2]?.canMoveDown, false);

  const designCode = readCanvas('DesignCanvasPreview.vue');
  assert.match(designCode, /<DesignOutlinePanel\b/);
  assert.match(designCode, /isCompareViewports/);
  assert.match(designCode, /key === 'flexDirection'/);
  assert.match(designCode, /key === 'gap'/);
});

test('useDesignDocument 无会话时按需拿权威 ID 写盘，缺少工作区能力时标错外抛', async () => {
  const runtime = await pluginRuntime();
  const {useDesignDocument} = runtime;
  const writeCalls: Array<Record<string, unknown>> = [];
  const watchCalls: Array<Record<string, unknown>> = [];

  /**
   * 用插件自己的 `activate` 绑定宿主能力：dist 里的 host.ts 是内联副本，
   * 直接 import `src/host.ts` 拿到的是另一个模块实例，绑不进去。
   */
  const activateWith = (workspace: unknown): (() => void) => {
    const disposers: Array<() => void> = [];
    const off = (): void => {};
    (runtime as unknown as {activate: (ctx: unknown) => () => void}).activate({
      pluginId: 'design-prototype',
      workspace,
      theme: {getTokensCss: () => ':root{}'},
      designCanvas: {onRequest: () => off, respond: off},
      previewTabs: {open: () => 'plugin:design-prototype:canvas-1', close: off, closeAll: off},
      slots: {contribute: () => { disposers.push(off); return off; }},
      commands: {register: () => { disposers.push(off); return off; }},
    });
    return () => { for (const stop of disposers) stop(); };
  };

  const stopHost = activateWith({
    writeDesignDocument: async (req: Record<string, unknown>) => {
      writeCalls.push(req);
      return {path: String(req.path), size: 32};
    },
    watchFile: async (req: Record<string, unknown>) => {
      watchCalls.push(req);
      return {content: '', path: String(req.path), dispose: () => {}};
    },
  });

  try {
    // 1. 无会话时通过 ensureSession 按需建会话，写盘与监听都用同一个权威 ID
    const sessionIdRef = ref<string | null>(null);
    let ensureCalls = 0;
    const scope = effectScope();
    const doc = scope.run(() => useDesignDocument({
      sessionId: sessionIdRef,
      ensureSession: async () => {
        ensureCalls += 1;
        return '2107364703088017408';
      },
      onExternalChange: () => {},
    }))!;

    const savedPath = await doc.save('<!DOCTYPE html><html><body>hi</body></html>', 'landing-prototype.html');
    assert.equal(savedPath, '.lingxi/design/landing-prototype.html');
    assert.equal(ensureCalls, 1);
    assert.equal(writeCalls.length, 1);
    assert.equal(writeCalls[0]?.sessionId, '2107364703088017408');
    assert.doesNotMatch(String(writeCalls[0]?.sessionId), /^temp-/);
    assert.equal(watchCalls[0]?.sessionId, '2107364703088017408');
    assert.equal(doc.status.value, 'saved');
    scope.stop();

    // 2. ensureSession 拒绝（未选工作空间）：必须标错并保留 boundPath 为空，不得建空会话
    const scopeErr = effectScope();
    const docErr = scopeErr.run(() => useDesignDocument({
      sessionId: ref(null),
      ensureSession: async () => {
        throw new Error('请先在左侧选择或创建项目工作空间，再保存设计原型或使用 AI 协同');
      },
      onExternalChange: () => {},
    }))!;
    await assert.rejects(() => docErr.save('<html><body>x</body></html>', 'landing.html'), /工作空间/);
    assert.equal(docErr.status.value, 'error');
    assert.equal(docErr.boundPath.value, '');
    scopeErr.stop();
  } finally {
    stopHost();
  }

  // 3. 宿主没给工作区能力（第三方插件）：保存必须报错而不是静默失败
  const stopNoWorkspace = activateWith(undefined);
  try {
    const scopeNoWs = effectScope();
    const docNoWs = scopeNoWs.run(() => useDesignDocument({
      sessionId: ref('1'),
      onExternalChange: () => {},
    }))!;
    await assert.rejects(() => docNoWs.save('<html><body>x</body></html>', 'a.html'), /工作区能力/);
    scopeNoWs.stop();
  } finally {
    stopNoWorkspace();
  }
});

test('画布工具栏与属性栏采用固定布局，无重排条件卸载且低频操作已收拢', () => {
  const designCode = readCanvas('DesignCanvasPreview.vue');

  // 顶部工具栏与属性行均禁止自由 wrap 折行，且存在固定的双行 .inspector-row 结构
  const topBarCss = designCode.slice(designCode.indexOf('.design-top-bar {'), designCode.indexOf('.design-inspector-bar {'));
  assert.match(topBarCss, /flex-wrap:\s*nowrap/);
  const rowCss = designCode.slice(designCode.indexOf('.inspector-row {'), designCode.indexOf('.inspector-group {'));
  assert.match(rowCss, /flex-wrap:\s*nowrap/);

  // 关键控件不再按「有没有选中元素 / 画布模式」条件挂载（会引发布局跳动），改为 disabled 占位
  const tagWith = (styleKey: string): string => {
    const at = designCode.indexOf(`$style.${styleKey}`);
    assert.ok(at > 0, `找不到 $style.${styleKey} 绑定`);
    const start = designCode.lastIndexOf('<', at);
    const end = designCode.indexOf('>', at);
    return designCode.slice(start, end);
  };
  for (const key of ['undoRedoGroup', 'deviceSwitch', 'designDocStatus', 'designInspectorBar']) {
    const tag = tagWith(key);
    assert.doesNotMatch(tag, /v-if="[^"]*(selectedElement|canvasMode)/, `$style.${key} 所在元素不许按选中态/模式条件挂载`);
  }
  assert.match(designCode, /:disabled="!canInspectElement \|\| currentStyles\.animationPreset === 'none'"/);

  // 低频操作已并入 Teleported 菜单，主工具栏不再保留独立的「重置」按钮
  assert.match(designCode, /<Teleport\s+to="body">/);
  assert.doesNotMatch(designCode, /\$style\.btnReset/);
});
