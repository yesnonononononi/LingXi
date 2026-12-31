import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {highlightCodeLines, resolveCodeLang} from '../src/utils/codeHighlight';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('右上角控制栏与预览面板过渡动画契约', () => {
  const chatViewSrc = fs.readFileSync(path.resolve(__dirname, '../src/views/chat/ChatView.vue'), 'utf8');
  const panelSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8');
  const tabsSrc = fs.readFileSync(path.resolve(__dirname, '../src/composables/useUnifiedPreviewTabs.ts'), 'utf8');

  // 1. 顶部横条：justify-between 两端分布，左会话名、右预览切换按钮（不再是盖在消息上的绝对定位胶囊）
  assert.match(
    chatViewSrc,
    /<header\s+data-testid="chat-header-bar"[\s\S]*?justify-between[\s\S]*?headerSessionName[\s\S]*?data-testid="chat-preview-toggle"/,
    '顶部横条必须 justify-between 布局：左侧会话名、右侧预览开关'
  );
  assert.doesNotMatch(
    chatViewSrc,
    /absolute right-4 top-3 z-30 inline-flex/,
    '预览入口不得再退化成悬浮在消息上的绝对定位胶囊'
  );
  // 横条常驻：它一旦跟着面板开合消失/出现，消息区高度会跳 44px（正是「不丝滑」的一半来源）。
  assert.doesNotMatch(
    chatViewSrc,
    /<header[\s\S]{0,200}?v-if="!previewPanelVisible"/,
    '顶部横条不得按预览面板显隐做 v-if，否则开合时消息区会跳一行高度'
  );

  // 2. 验证保留了稳定的测试钩子
  assert.match(chatViewSrc, /data-testid="chat-preview-toggle"/, '必须保留右侧预览开关测试钩子');
  assert.match(chatViewSrc, /data-testid="token-audit-entry"/, '必须保留用量审计测试钩子');

  // 3. 面板显隐只有一条链路：宿主不发 Transition、不改 v-if，显隐由 :visible 交给面板自己过渡
  assert.match(
    chatViewSrc,
    /<FilePreviewPanel\s+v-if="panelMounted"[\s\S]{0,120}?:visible="previewPanelVisible"/,
    '面板必须以 :visible 驱动显隐（v-if 只管挂载），否则收起动画没有机会播完'
  );
  assert.doesNotMatch(chatViewSrc, /<Transition name="preview-panel-slide">/, '滑动过渡归面板自己，宿主不得再包一层 Transition');
  assert.doesNotMatch(chatViewSrc, /\.preview-panel-slide-enter-active/, '宿主里不得再留 preview-panel-slide 死样式');
  assert.doesNotMatch(chatViewSrc, /\.panel-entries-fade-enter-active/, '横条常驻后 panel-entries-fade 是死样式，必须删掉');

  // 4. 可见性是单一真源：统一由 previewPanelOpen 驱动
  assert.match(tabsSrc, /const previewPanelOpen = ref\(false\);/, '面板展开态必须有独立真源');
  assert.match(
    chatViewSrc,
    /const previewPanelVisible = computed<boolean>\(\(\) => previewPanelOpen\.value\);/,
    '可见性必须只由 previewPanelOpen 派生'
  );

  // 5. 面板侧：宽度过渡 + 固定宽度画布（裁切窗口），内容不随每一帧重排
  const ruleBody = (code: string, selector: string): string => {
    const at = code.indexOf(selector);
    assert.ok(at >= 0, `缺少规则：${selector}`);
    return code.slice(code.indexOf('{', at) + 1, code.indexOf('}', at));
  };
  const shellRule = ruleBody(panelSrc, '.file-preview-panel {');
  assert.match(shellRule, /width: 0;/, '外壳默认宽度必须是 0（收起态），展开才有起点可插值');
  assert.match(shellRule, /overflow: hidden;/, '外壳必须裁掉画布溢出的部分，宽度动画才只改裁切窗口');
  assert.match(shellRule, /transition: width 240ms cubic-bezier\(0\.16, 1, 0\.3, 1\);/, '外壳必须有一次性的宽度过渡');
  assert.match(ruleBody(panelSrc, '.file-preview-panel.is-resizing {'), /transition: none;/, '拖拽调宽必须没有过渡');
  assert.match(ruleBody(panelSrc, '.panel-canvas {'), /width: var\(--lx-preview-canvas-w, 540px\)/, '画布必须固定宽度，不能跟随外壳每帧重排');
  assert.match(panelSrc, /<div class="panel-canvas">/, '内容必须落在固定宽度画布里');
  assert.doesNotMatch(panelSrc, /position: absolute; inset: 0; z-index: 40; width: 100%;/, '最大化不得再靠绝对定位（无法参与宽度过渡）');

  // 6. 原生网页视图：滑动期间（含侧栏开合带动的最大化面板改宽）必须停更（它浮在 DOM 上、不参与过渡也不被裁切）
  assert.match(panelSrc, /:sliding="nativePageSliding"/, '页面模式必须拿到停更信号');
  assert.match(
    panelSrc,
    /\(Boolean\(props\.layoutSliding\) && maximized\.value && isPageMode\.value\)/,
    '侧栏开合带动的面板改宽必须纳入原生网页视图停更'
  );
  const pageSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/ProjectPagePreview.vue'), 'utf8');
  assert.match(pageSrc, /const scheduleViewport = \(\): void => \{\s*if \(props\.sliding\) return;/, '滑动期间必须拦掉逐帧布局同步');
  assert.match(pageSrc, /watch\(\(\) => props\.sliding, applySliding\)/, '滑动结束必须补一次对位');
});

test('正文文件链接点开后预览面板必须自动展开', () => {
  const chatViewSrc = fs.readFileSync(path.resolve(__dirname, '../src/views/chat/ChatView.vue'), 'utf8');
  const tabsSrc = fs.readFileSync(path.resolve(__dirname, '../src/composables/useUnifiedPreviewTabs.ts'), 'utf8');

  // 1. 注入给 MarkdownRenderer / ToolCallRenderer / TurnFileChangeCard 的必须是包装过的入口。
  assert.doesNotMatch(
    chatViewSrc,
    /provide\(FILE_PREVIEW_KEY, openFilePreview\)/,
    '不得把 useFilePreview 的 openFilePreview 直接 provide：它不展开面板'
  );
  assert.match(
    chatViewSrc,
    /provide\(FILE_PREVIEW_KEY, openFilePreviewInPanel\)/,
    'FILE_PREVIEW_KEY 必须注入会同时展开面板的包装入口'
  );

  // 2. 包装入口必须三件事齐全：开标签、激活统一文件 tab、展开面板。
  const start = tabsSrc.indexOf('const openFilePreviewInPanel = ');
  assert.ok(start >= 0, '缺少 openFilePreviewInPanel 实现');
  const body = tabsSrc.slice(start, tabsSrc.indexOf('\n  };', start));
  assert.match(body, /openFilePreview\(/, '包装入口必须先开标签');
  assert.match(body, /resolvePreviewPath\(/, '相对地址必须在打开标签时就锚成绝对地址，否则切工作区后同一标签会解析到别的目录');
  assert.match(body, /activeTabKey\.value = key;/, '包装入口必须激活对应统一文件 tab');
  assert.match(body, /showPreviewPanel\(\);/, '包装入口必须展开面板（唯一展开入口 showPreviewPanel）');

  // 3. 宿主自己的打开路径也不许绕过包装入口（日志跳转曾直接调裸函数）。
  assert.doesNotMatch(
    chatViewSrc,
    /openFilePreview\(\{/,
    '宿主内所有打开文件的调用都必须走 openFilePreviewInPanel，不得直呼裸 openFilePreview'
  );
});

test('diff 预览框文字按照代码风格与语法高亮渲染契约', async () => {
  const panelSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8');

  // 1. 着色只有一份实现：面板自己不再直接持有高亮库（逐行调 hljs 时 `.vue` 整段拿不到 token）
  assert.doesNotMatch(
    panelSrc,
    /from 'highlight\.js'/,
    '差异视图着色必须走 utils/codeHighlight，不得在面板里另引高亮库'
  );
  assert.match(panelSrc, /from '\.\.\/\.\.\/utils\/codeHighlight'/, 'FilePreviewPanel 必须复用统一的代码着色实现');
  assert.match(
    panelSrc,
    /v-html="diffLineHtml\[index\]"/,
    'diff-text 必须渲染与 mergedLines 同下标的逐行 HTML'
  );

  // 3. 验证 diff-preview CSS 样式使用了标准代码等宽字体、tab-size、行号分隔线
  assert.match(panelSrc, /font-family: var\(--font-lx-code/, 'diff-preview 必须优先消费 --font-lx-code 并在未声明时兜底等宽代码字体');
  assert.match(panelSrc, /tab-size: 4/, 'diff-preview 必须设置 tab-size: 4 规范代码缩进');
  assert.match(panelSrc, /border-right: 1px solid var\(--file-line\)/, 'diff 行号列必须具有右侧分隔线规范排版');

  // 4. 语言映射：`.vue` 必须按 vue（含 `<script>` 段）着色；映射成 xml 时 TS 一个 token 都拿不到
  assert.equal(resolveCodeLang('ChatMessageItem.vue'), 'vue');
  assert.equal(resolveCodeLang('codeHighlight.ts'), 'typescript');
  assert.equal(resolveCodeLang('README.md'), 'markdown');
  assert.equal(resolveCodeLang('notes.unknown'), '', '未知扩展名必须返回空串，按纯文本渲染');

  // 5. 行为：整份切片才对，跨行结构不能被逐行解析切开
  const sample = [
    '<script setup lang="ts">',
    'const label = `',
    'const notAKeyword',
    '`;',
    '</script>',
  ].join('\n');
  const lines = await highlightCodeLines(sample, 'vue', true);
  assert.equal(lines.length, 5, '逐行 HTML 行数必须与入参一致，多一行少一行都会让颜色串行');
  assert.ok(
    (lines[1]!.match(/color:#[0-9a-f]{6}/gi) ?? []).length >= 3,
    '.vue 的 script 段必须按 TS 着色（关键字 / 标识符 / 字符串各有颜色）'
  );
  assert.equal(
    (lines[2]!.match(/<span /g) ?? []).length,
    1,
    '模板字符串跨行时中间那行必须是整体字符串 token；逐行着色会把它当成关键字'
  );
});

test('差异视图两侧着色都以 mergedLines 为数据源，换记录要重取差异', () => {
  const panelSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8');
  const start = panelSrc.indexOf('const refreshDiffHighlight = ');
  assert.ok(start >= 0, '缺少差异着色实现');
  const body = panelSrc.slice(start, panelSrc.indexOf('};', start));

  // 新增侧必须从「非删除行」自己拼：hunk 与磁盘内容不符时，非删除行并不等于磁盘原文，
  // 直接喂 activeText.content 再按游标回填，会把别的行硬塞给 + 行。
  assert.doesNotMatch(body, /highlightCodeLines\(activeText/, '新增侧不得直接喂磁盘原文');
  assert.match(body, /line\.kind !== 'del'/, '新增侧必须由 mergedLines 的非删除行拼成');
  assert.match(body, /line\.kind !== 'add'/, '删除侧必须由 mergedLines 的非新增行拼成');

  // 同一文件切到另一条编辑记录时标签是复用的（只改 request.edit），必须跟着重取差异，
  // 否则左侧还是上一条记录的 patch，右侧已经是最新源码。
  assert.match(panelSrc, /const editIdentity = computed<string>/, '换记录的重取判据缺失');
  assert.match(panelSrc, /watch\(\[activeFileIdResolved, editIdentity\]/, '换记录必须重取差异，不能只盯标签 id');

  // 刷新时也要重取当前档位差异，不能只让宿主重读磁盘源码。
  assert.match(panelSrc, /const refreshActive = \(\): void =>/, '缺少同步刷新差异的 refreshActive');
  assert.match(panelSrc, /@click="refreshActive"/, '刷新按钮必须走 refreshActive 重取差异');

  // 行号列使用等宽数字，避免滚动时行号宽度抖动。
  const diffNoAt = panelSrc.indexOf('.diff-no {');
  assert.ok(diffNoAt >= 0, '缺少 .diff-no 样式规则');
  const diffNoRule = panelSrc.slice(diffNoAt, panelSrc.indexOf('}', diffNoAt));
  assert.match(diffNoRule, /font-variant-numeric:\s*tabular-nums;/, '.diff-no 必须使用 tabular-nums 等宽数字');
});

test('档位说明条常驻：渲染在滚动容器之外，宽行横向滚动不会把它推走', () => {
  const panelSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8');

  // 说明条是面板的标题栏，不是文件内容：块级元素宽度按包含块（面板宽度）算，
  // 放进 .diff-preview 后宽行一横向滚动就把它整条推到左边，下边框只在首屏宽度上留一截。
  const noteAt = panelSrc.indexOf('class="diff-note"');
  const previewAt = panelSrc.indexOf('<div class="diff-preview">');
  assert.ok(noteAt > 0 && previewAt > 0, '缺少档位说明条或差异滚动区');
  assert.ok(noteAt < previewAt, '说明条必须渲染在滚动容器之外，否则宽行横向滚动会把它一起推走');

  // 左列纵向分两段：说明条按内容高度，正文吃掉剩余高度。
  assert.match(panelSrc, /\.diff-main \{[^}]*flex-direction: column/, '左列必须是纵向 flex 容器');
  assert.match(panelSrc, /\.diff-main > \.diff-note \{ flex: none; \}/, '说明条不参与伸缩，滚动区才吃得到剩余高度');
  assert.match(panelSrc, /\.diff-main > \.diff-preview \{[^}]*min-height: 0/, '差异滚动区必须能收缩，否则会顶破面板');
  assert.doesNotMatch(panelSrc, /\.diff-workbench > \.diff-preview/, '差异正文已下沉一层，右列定位选择器要跟着改');

  // 显示条件只能有一处真值来源：模板里不再重复判档位与加载态。
  assert.match(panelSrc, /const diffNoteVisible = computed<boolean>/, '说明条显示条件必须收敛成一个 computed');
});

test('控制栏关闭防漂移与侧边栏防挤压布局契约', () => {
  const chatViewSrc = fs.readFileSync(path.resolve(__dirname, '../src/views/chat/ChatView.vue'), 'utf8');
  const sidebarSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/Sidebar.vue'), 'utf8');
  const appSrc = fs.readFileSync(path.resolve(__dirname, '../src/App.vue'), 'utf8');
  const previewSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/ProjectPagePreview.vue'), 'utf8');

  // 1. 横条常驻后不再有入场过渡；这里改为钉住「滑动时长是同一份真源」：CSS 与 JS 都必须是 240ms
  assert.match(
    chatViewSrc,
    /<FilePreviewPanel\s+v-if="panelMounted"/,
    '面板挂载与显隐必须分离（v-if 只管挂载）'
  );
  const panelSrcForTiming = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8');
  assert.match(panelSrcForTiming, /const SLIDE_MS = 240;/, 'JS 侧滑动时长常量必须存在');
  assert.match(panelSrcForTiming, /transition: width 240ms/, 'CSS 侧滑动时长必须与 SLIDE_MS 一致');

  // 2. 聊天壳按「顶栏独立盒子 + 下方工作区行（左侧会话栏 / 右侧消息展示区）」划分，主视窗 flex 容器必须具有 min-w-0 约束
  assert.match(
    chatViewSrc,
    /lx-chat-shell relative flex flex-col h-dvh w-full overflow-hidden/,
    'ChatView 根壳必须是纵向 flex-col，使顶栏与下方工作区在流内分离'
  );
  assert.match(
    chatViewSrc,
    /<div data-slot="chat-workspace-body" class="relative z-10 flex flex-1 min-h-0 w-full overflow-hidden">/,
    'ChatView 顶栏下方工作区必须是 flex-1 min-h-0 横向容器，承载左侧会话栏与右侧消息展示区'
  );
  assert.match(
    chatViewSrc,
    /<div class="relative z-10 flex-1 min-w-0 flex h-full overflow-hidden">/,
    'ChatView 主视窗 flex-1 容器必须声明 min-w-0 避免内容撑大挤压侧栏'
  );

  // 3. Sidebar aside 根节点必须包含 shrink-0 与 overflow-hidden，且内部使用固定目标宽度画布避免展开瞬间文字折行挤压
  assert.match(
    sidebarSrc,
    /<aside[\s\S]*?shrink-0[\s\S]*?overflow-hidden/,
    'Sidebar 根容器必须具有 shrink-0 与 overflow-hidden 防止弹性挤压与裁切溢出'
  );
  assert.match(
    sidebarSrc,
    /isCollapsed \? 'w-0' : 'w-64'/,
    'Sidebar 收起后宽度必须归零（整列隐藏），不得再留图标条'
  );
  assert.match(
    sidebarSrc,
    /<div class="h-full w-64">/,
    'Sidebar 内部画布必须固定 256px，避免宽度过渡期间内容被逐帧压缩折行'
  );

  // 4. App.vue desktop-content 必须禁用横向滚动，防止页面横向漂移
  assert.match(
    appSrc,
    /\.desktop-content\s*\{[\s\S]*?overflow-x:\s*hidden/,
    'App.vue desktop-content 必须配置 overflow-x: hidden 杜绝横向漂移'
  );

  // 5. ProjectPagePreview 禁止对父级容器调用 scrollIntoView 导致整页横向滑动
  assert.doesNotMatch(
    previewSrc,
    /\.parentElement\?\.scrollIntoView/,
    'ProjectPagePreview 禁止对父容器调用 scrollIntoView，应操作容器 scrollLeft'
  );

  // 6. 面板横向让位必须靠「宽度」过渡（transform 只会浮在对话上，右侧不会让出空间）
  assert.match(
    fs.readFileSync(path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'), 'utf8'),
    /transition: width 240ms cubic-bezier\(0\.16, 1, 0\.3, 1\);/,
    '面板宽度过渡必须存在，否则 flexbox 会瞬间扣减宽度挤压左侧正文区'
  );
});

test('代码着色只有一套实现：三处代码渲染共用 utils/codeHighlight', () => {
  const sourceRoot = path.resolve(__dirname, '../src');
  const offenders: string[] = [];
  const walk = (dir: string): void => {
    for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
      if (entry.name === 'node_modules' || entry.name.startsWith('.')) continue;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
        continue;
      }
      if (!/\.(vue|ts|css)$/.test(entry.name)) continue;
      const text = fs.readFileSync(full, 'utf8');
      for (const needle of ['highlight.js', 'hljs', 'monaco-editor', 'vue-monaco-editor']) {
        if (text.includes(needle)) offenders.push(`${path.relative(sourceRoot, full)}: ${needle}`);
      }
    }
  };
  walk(sourceRoot);
  assert.deepEqual(offenders, [], `不得再引入第二套代码渲染/高亮实现:\n${offenders.join('\n')}`);

  const consumers = [
    '../src/components/chat/FilePreviewPanel.vue',
    '../src/utils/markdown.ts',
  ];
  for (const relative of consumers) {
    const text = fs.readFileSync(path.resolve(__dirname, relative), 'utf8');
    assert.match(text, /from '\.{1,2}\/[^']*codeHighlight'/, `${relative} 必须复用 codeHighlight，不得自建着色路径`);
  }
});
