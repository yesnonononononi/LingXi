import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { effectScope, ref } from 'vue';
import {
  buildDesignAiPrompt,
  buildDesignAnimationCss,
  buildDesignCommentsAiPrompt,
  buildDesignHandoffPrompt,
  buildDesignVariantPaths,
  buildDesignVariantsPrompt,
  DESIGN_ANIMATION_PRESETS,
  DESIGN_QUICK_BLOCKS,
  DESIGN_STARTER_TEMPLATES,
  type ElementLike,
  type OutlineElementLike,
  collectDesignOutlineNodes,
  extractDesignSystemTokens,
  extractElementStyleSummary,
  formatStyleSummary,
  parseDesignTweakVars,
  resolveAnimationCssValue,
  resolveElementBreadcrumb,
  resolveElementLabel,
  resolveElementSelector,
} from '../src/utils/designCanvasHelpers.ts';
import {
  buildDesignDocumentPath,
  DESIGN_DOCUMENT_DIR,
  useDesignDocument,
} from '../src/composables/useDesignDocument.ts';
import {
  computeDesignVersionDiff,
  useDesignVersions,
} from '../src/composables/useDesignVersions.ts';
import {useDesignComments} from '../src/composables/useDesignComments.ts';

test('预设模板列表包含 4 套独立模板且 HTML 完整', () => {
  assert.equal(DESIGN_STARTER_TEMPLATES.length, 4);
  const ids = new Set(DESIGN_STARTER_TEMPLATES.map(item => item.id));
  assert.equal(ids.size, 4);
  for (const tpl of DESIGN_STARTER_TEMPLATES) {
    assert.ok(tpl.fileName.endsWith('.html'));
    assert.match(tpl.html, /<!DOCTYPE html>/i);
    assert.match(tpl.html, /<body>[\s\S]*<\/body>/i);
  }
});

test('快速插入组件库包含常用模块且片段非空', () => {
  assert.ok(DESIGN_QUICK_BLOCKS.length >= 4);
  for (const block of DESIGN_QUICK_BLOCKS) {
    assert.ok(block.html.trim().startsWith('<'));
  }
});

test('元素标签、选择器与 DOM 面包屑解析忽略 moveable 辅助类名', () => {
  const bodyNode: ElementLike = { tagName: 'BODY' };
  const sectionNode: ElementLike = {
    tagName: 'SECTION',
    className: 'hero moveable-dragging',
    parentElement: bodyNode,
  };
  const buttonNode: ElementLike = {
    tagName: 'BUTTON',
    className: 'btn-primary moveable-target',
    getAttribute: (name: string) => (name === 'data-label' ? '主行动按钮' : null),
    parentElement: sectionNode,
  };

  assert.equal(resolveElementLabel(buttonNode), '主行动按钮');
  assert.equal(resolveElementLabel(sectionNode), 'section.hero');
  assert.equal(resolveElementSelector(buttonNode), 'body > section.hero > button.btn-primary');

  const chain = resolveElementBreadcrumb(buttonNode);
  assert.deepEqual(
    chain.map(node => node.label),
    ['body', 'section.hero', '主行动按钮']
  );
  assert.deepEqual(
    chain.map(node => node.depth),
    [0, 1, 2]
  );
});

test('AI 协同设计提示词构建：选中组件优先输出选择器与局部 HTML，长代码安全截断', () => {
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
  const canvasPrompt = buildDesignAiPrompt({
    instruction: '整体改为双栏结构',
    fullHtml: hugeHtml,
  });
  assert.match(canvasPrompt, /truncated \(4011 chars total\)/);
});

test('DesignCanvasPreview -> FilePreviewPanel -> ChatView 对话桥接与样式分支完整接线', () => {
  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const read = (rel: string) => fs.readFileSync(path.resolve(currentDir, '..', rel), 'utf8');
  const designCode = read('src/components/chat/DesignCanvasPreview.vue');
  const panelCode = read('src/components/chat/FilePreviewPanel.vue');
  const chatCode = read('src/views/chat/ChatView.vue');

  assert.match(designCode, /emit\('sendToChat'/);
  assert.match(designCode, /key === 'textAlign'/);
  assert.match(designCode, /duplicateSelectedElement/);
  assert.match(designCode, /toggleCodeView/);
  assert.match(designCode, /class="font-size-input"/);
  assert.match(designCode, /<LxSelect\b/);
  assert.doesNotMatch(designCode, /<select\b/, '动画下拉框应统一使用全局 LxSelect 组件');
  assert.match(designCode, /applyAnimationPreset/);
  assert.match(designCode, /replaySelectedAnimation/);
  assert.doesNotMatch(designCode, /instanceof\s+HTMLElement/, 'iframe 跨 realm 元素禁止使用 instanceof HTMLElement');
  assert.match(panelCode, /@sendToChat="emit\('sendToChat', \$event\)"/);
  assert.match(chatCode, /@sendToChat="handleDesignSendToChat"/);
  const sendCalls = designCode.match(/emit\('sendToChat',\s*\{[^}]+\}\)/g) ?? [];
  assert.equal(sendCalls.length, 4, 'DesignCanvasPreview 应有 4 处 AI 协同发送调用');
  for (const call of sendCalls) {
    assert.match(call, /autoSend:\s*true/, `所有画布 sendToChat 必须自动发送: ${call}`);
  }
  assert.match(chatCode, /if\s*\(payload\.autoSend\)\s*\{[\s\S]*?handleSendMessage\(prompt,\s*chatMode\.value === 'plan',\s*null,\s*null,\s*files\)/);
  assert.match(chatCode, /inputAreaRef\.value\?\.setInputText\(payload\.prompt\)/);
});

test('内置过渡动画预设、keyframes 生成与 CSS 值解析', () => {
  const ids = DESIGN_ANIMATION_PRESETS.map(item => item.id);
  for (const required of ['none', 'fade-in', 'fade-in-out', 'zoom-in', 'zoom-out', 'drawer-left', 'drawer-right', 'drawer-top', 'drawer-bottom', 'bounce-in']) {
    assert.ok(ids.includes(required as typeof ids[number]), `缺少内置动画预设: ${required}`);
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

test('设计原型文件绑定路径生成与 AI 闭环提示词（携带 filePath 不再贴整页 HTML）', () => {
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

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const read = (rel: string) => fs.readFileSync(path.resolve(currentDir, '..', rel), 'utf8');
  const designCode = read('src/components/chat/DesignCanvasPreview.vue');
  const panelCode = read('src/components/chat/FilePreviewPanel.vue');
  const chatCode = read('src/views/chat/ChatView.vue');

  assert.match(designCode, /useDesignDocument\(/);
  assert.match(designCode, /saveDesignDocument/);
  assert.match(designCode, /sessionId\?:\s*string \| number \| null/);
  assert.match(panelCode, /:sessionId="props\.sessionId"/);
  assert.match(chatCode, /:sessionId="localActiveId"/);
});

test('版本历史管理：去重记录、数量上限、差异计算与回退接线', () => {
  const { versions, recordVersion, clearVersions } = useDesignVersions();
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
  assert.ok(diff.lines.some(l => l.kind === 'add' && l.text.includes('<p>v2</p>')));

  clearVersions();
  assert.equal(versions.value.length, 0);
});

test('元素锚定评论：增删改状态与批量提交 AI 提示词构建', () => {
  const { comments, unresolvedComments, addComment, toggleResolve, removeComment, resolveAll } = useDesignComments();
  const c1 = addComment('body > header > button.cta', 'button.cta', '增大按钮内边距');
  const c2 = addComment('body > main > h1', 'h1', '字体改为 36px');
  assert.ok(c1 && c2);
  assert.equal(unresolvedComments.value.length, 2);

  toggleResolve(c1.id);
  assert.equal(unresolvedComments.value.length, 1);

  const batchPrompt = buildDesignCommentsAiPrompt({
    fileName: 'landing.html',
    filePath: '.lingxi/design/landing.html',
    comments: unresolvedComments.value,
  });
  assert.match(batchPrompt, /\.lingxi\/design\/landing\.html/);
  assert.match(batchPrompt, /1\. \[h1\] `body > main > h1`：字体改为 36px/);
  assert.doesNotMatch(batchPrompt, /增大按钮内边距/);

  resolveAll();
  assert.equal(unresolvedComments.value.length, 0);
  removeComment(c2.id);
  assert.equal(comments.value.length, 1);

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const designCode = fs.readFileSync(path.resolve(currentDir, '../src/components/chat/DesignCanvasPreview.vue'), 'utf8');
  assert.match(designCode, /<DesignVersionPanel\b/);
  assert.match(designCode, /<DesignCommentLayer\b/);
  assert.match(designCode, /submitAllCommentsToAi/);
  assert.match(designCode, /restoreVersion/);
});

test('第三期：实时调参解析、设计令牌注入、多方案路径与代码交接提示词', () => {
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

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const designCode = fs.readFileSync(path.resolve(currentDir, '../src/components/chat/DesignCanvasPreview.vue'), 'utf8');
  assert.match(designCode, /<DesignTweakPanel\b/);
  assert.match(designCode, /<DesignVariantsModal\b/);
  assert.match(designCode, /exportPng/);
  assert.match(designCode, /exportPdf/);
  assert.match(designCode, /handoffToCode/);
});

test('Design 发给 AI 附带计算布局/样式摘要与画布截图接线', () => {
  const summary = extractElementStyleSummary(
    { width: 320.4, height: 48.2 },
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

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const read = (rel: string) => fs.readFileSync(path.resolve(currentDir, '..', rel), 'utf8');
  const designCode = read('src/components/chat/DesignCanvasPreview.vue');
  const chatCode = read('src/views/chat/ChatView.vue');
  assert.match(designCode, /renderCanvasSnapshotFile/);
  assert.match(designCode, /extractElementStyleSummary/);
  assert.match(chatCode, /payload\.files && payload\.files\.length > 0/);
});

test('P2 画布增强：DOM 层级树解析（忽略辅助节点）、流式布局控制与双端视口对比接线', () => {
  const body: OutlineElementLike = { tagName: 'BODY', children: [] };
  const header: OutlineElementLike = { tagName: 'HEADER', className: 'nav', parentElement: body, children: [] };
  const btn: OutlineElementLike = { tagName: 'BUTTON', className: 'cta', parentElement: header, style: { display: 'none' } };
  const main: OutlineElementLike = { tagName: 'MAIN', className: 'hero', parentElement: body };
  const moveableBox: OutlineElementLike = { tagName: 'DIV', className: 'moveable-control-box', parentElement: body };
  const scriptTag: OutlineElementLike = { tagName: 'SCRIPT', parentElement: body };
  header.children = [btn];
  body.children = [header, moveableBox, scriptTag, main];

  const { nodes } = collectDesignOutlineNodes(body);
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

  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const designCode = fs.readFileSync(path.resolve(currentDir, '../src/components/chat/DesignCanvasPreview.vue'), 'utf8');
  assert.match(designCode, /<DesignOutlinePanel\b/);
  assert.match(designCode, /isCompareViewports/);
  assert.match(designCode, /key === 'flexDirection'/);
  assert.match(designCode, /key === 'gap'/);
});

test('useDesignDocument 无会话时按需调用 ensureSession 拿权威 ID 写盘，缺少工作空间时标错外抛', async () => {
  const prevWindow = (globalThis as any).window;
  const writeCalls: Array<Record<string, unknown>> = [];
  const readCalls: Array<Record<string, unknown>> = [];

  (globalThis as any).window = {
    location: { origin: 'http://localhost:5173' },
    electronAPI: {
      writeDesignDocument: async (req: Record<string, unknown>) => {
        writeCalls.push(req);
        return { ok: true, data: { path: String(req.path), size: 32 } };
      },
      previewFile: async (req: Record<string, unknown>) => {
        readCalls.push(req);
        return {
          ok: true,
          data: { path: String(req.path), content: '<!DOCTYPE html><html><body>hi</body></html>', encoding: 'UTF-8', size: 41, truncated: false, watchId: 'w-1' },
        };
      },
      onFileChanged: () => () => {},
      unwatchFile: async () => {},
    },
  };

  try {
    // 1. 无会话时通过 ensureSession 按需建会话，并把真实 ID 同时用于 writeDesignDocument 与紧接着的 readBack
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
    assert.equal(readCalls[0]?.sessionId, '2107364703088017408');
    assert.equal(doc.status.value, 'saved');
    scope.stop();

    // 2. 未选定工作空间时 ensureSession 拒绝：必须标错并保留 boundPath 为空，不得建空会话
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
    (globalThis as any).window = prevWindow;
  }
});

test('DesignCanvasPreview 顶部工具栏与属性栏采用固定布局，无重排条件卸载且低频操作已收拢', () => {
  const currentDir = path.dirname(fileURLToPath(import.meta.url));
  const designCode = fs.readFileSync(path.resolve(currentDir, '../src/components/chat/DesignCanvasPreview.vue'), 'utf8');

  // 顶部工具栏与属性行均禁止自由 wrap 折行，且存在固定的双行 .inspector-row 结构
  const topBarCss = designCode.slice(designCode.indexOf('.design-top-bar {'), designCode.indexOf('.design-inspector-bar {'));
  assert.match(topBarCss, /flex-wrap:\s*nowrap/);
  const rowCss = designCode.slice(designCode.indexOf('.inspector-row {'), designCode.indexOf('.inspector-group {'));
  assert.match(rowCss, /flex-wrap:\s*nowrap/);

  // 关键控件不再使用会引发布局跳动的 v-if 条件挂载（改为 disabled 占位）
  assert.doesNotMatch(designCode, /<div\s+v-if="[^"]*"\s+class="undo-redo-group"/);
  assert.doesNotMatch(designCode, /<div\s+v-if="[^"]*"\s+class="device-switch"/);
  assert.doesNotMatch(designCode, /<span\s+v-if="[^"]*"\s+class="design-doc-status"/);
  assert.doesNotMatch(designCode, /<div\s+v-if="[^"]*(selectedElement|canvasMode)[^"]*"\s+class="design-inspector-bar"/);
  assert.match(designCode, /:disabled="!canInspectElement \|\| currentStyles\.animationPreset === 'none'"/);

  // 低频操作已并入 Teleported 菜单，主工具栏不再保留独立 .btn-reset
  assert.match(designCode, /<Teleport\s+to="body">/);
  assert.doesNotMatch(designCode, /class="btn-reset"/);
});
