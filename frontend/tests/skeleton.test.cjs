/**
 * 全局骨架屏样式与组件契约。
 *
 * 锁四件事：
 * 1. 全局样式 `src/styles/skeleton.css` 必须被 `src/style.css` 引入，避免组件挂类静默失效。
 * 2. 配色与圆角只消费 `--lx-*` 令牌，不写死 hex / rgba，明暗双主题与插件换肤自动生效。
 * 3. 扫光动画使用 compositor 友好的 `transform` 且仅在 `prefers-reduced-motion: no-preference`
 *    下启用，同时提供 `forced-colors: active` 兜底。
 * 4. 业务页面使用统一骨架屏，不再残留私有的 `.sec-skeleton` 或旧式居中旋转加载圈。
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const read = rel => fs.readFileSync(path.resolve(__dirname, '..', rel), 'utf8');
const stripComments = source => source
  .replace(/\/\*[\s\S]*?\*\//g, '')
  .replace(/<!--[\s\S]*?-->/g, '');

const css = read('src/styles/skeleton.css');
const styleEntry = read('src/style.css');
const skeletonComponent = read('src/components/common/LxSkeleton.vue');
const securityTab = read('src/views/settings/tabs/SecurityTab.vue');

test('骨架屏样式必须被入口样式表引入', () => {
  assert.match(styleEntry, /@import\s+"\.\/styles\/skeleton\.css";/,
    'style.css 未引入 skeleton.css，组件挂 .lx-skeleton 不会有任何样式');
});

test('骨架屏样式仅消费主题令牌，使用 transform 扫光并适配无障碍偏好', () => {
  const cleanCss = stripComments(css);
  assert.match(cleanCss, /\.lx-skeleton\s*\{/, '缺少 .lx-skeleton 基础类');
  assert.match(cleanCss, /@keyframes\s+lx-skeleton-shimmer\s*\{/, '缺少骨架扫光关键帧');
  assert.match(cleanCss, /transform:\s*translateX\(/, '扫光动画必须使用 transform 以走合成层');
  assert.match(cleanCss, /var\(--lx-text-primary\)/, '骨架配色必须基于 --lx-text-primary 令牌');
  assert.match(cleanCss, /var\(--lx-radius-sm\)/, '骨架圆角必须消费 --lx-radius-sm 令牌');
  assert.doesNotMatch(cleanCss, /#[0-9a-fA-F]{3,8}\b/, '骨架样式不允许硬编码 hex 色值');
  assert.doesNotMatch(cleanCss, /rgba?\(/, '骨架样式不允许硬编码 rgb/rgba 色值');
  assert.match(cleanCss, /@media\s*\(prefers-reduced-motion:\s*no-preference\)/,
    '应通过 prefers-reduced-motion: no-preference 渐进启用动画');
  assert.match(cleanCss, /@media\s*\(forced-colors:\s*active\)/,
    '缺少 forced-colors: active 高对比度模式兜底');
});

test('SecurityTab 不再保留私有骨架屏样式实现', () => {
  assert.doesNotMatch(securityTab, /sec-skeleton|sec-shimmer/,
    '安全中心已统一接入全局 .lx-skeleton，不得保留重复的局部 shimmer 样式');
});

test('核心内容区已切换为 LxSkeleton，不再使用旧式居中转圈加载', () => {
  const targets = [
    'src/components/chat/ChatMessageList.vue',
    'src/components/common/ScrollCursorLoader.vue',
    'src/components/chat/SubSessionDetailDrawer.vue',
    'src/components/chat/FilePreviewPanel.vue',
    'src/components/chat/WorkspaceFileTree.vue',
    'src/components/chat/BackgroundTaskOutputView.vue',
    'src/components/chat/ChatInputBranchMenu.vue',
    'src/components/chat/ChatInputPlusMenu.vue',
    'src/components/chat/TeamModal.vue',
    'src/components/chat/scheduled/ScheduledTaskListPane.vue',
    'src/components/chat/scheduled/ScheduledTaskAuditList.vue',
    'src/views/settings/tabs/ModelsTab.vue',
    'src/views/settings/tabs/AgentsTab.vue',
    'src/views/settings/tabs/TeamsTab.vue',
    'src/views/settings/tabs/McpTab.vue',
    'src/views/settings/tabs/PersonalizationTab.vue',
    'src/views/settings/tabs/BatchModelsForm.vue',
    'src/views/settings/tabs/PluginsTab.vue',
    'src/views/model/ModelFormView.vue',
  ];
  for (const rel of targets) {
    const src = stripComments(read(rel));
    assert.match(src, /<LxSkeleton\b/, `${rel} 应使用 LxSkeleton 渲染加载骨架屏`);
  }

  for (const rel of [
    'src/components/chat/ChatMessageList.vue',
    'src/components/common/ScrollCursorLoader.vue',
    'src/components/chat/SubSessionDetailDrawer.vue',
  ]) {
    assert.doesNotMatch(stripComments(read(rel)), /\banimate-spin\b/,
      `${rel} 不应再保留旧式旋转加载圈`);
  }
});

test('LxSkeleton 正确处理无障碍隐藏与状态文案', () => {
  assert.match(skeletonComponent, /aria-busy="true"/, 'LxSkeleton 根容器必须声明 aria-busy="true"');
  assert.match(skeletonComponent, /class="sr-only"/, '提供 label 时必须通过 sr-only 暴露状态文案');
  assert.match(skeletonComponent, /aria-hidden="true"/, '纯视觉骨架条带必须对屏幕阅读器隐藏');
});
