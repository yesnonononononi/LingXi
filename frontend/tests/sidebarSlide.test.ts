import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {effectScope, nextTick, ref} from 'vue';
import {
  SIDEBAR_SLIDE_FALLBACK_MS,
  useSidebarSlide,
  type SidebarSlideSignal,
} from '../src/composables/sidebar/useSidebarSlide';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const read = (relative: string): string => fs.readFileSync(path.resolve(__dirname, relative), 'utf8');

/**
 * 侧栏宽度过渡信号护栏：过渡期间原生网页视图必须停更，落定后必须恢复。
 *
 * <p>真实缺陷风险有三处：折叠状态变了不置位（手动点折叠时内嵌网页弹动位移）、
 * `transitionend` 不来就永久停更（页面一直不显示）、快速连点把信号留在错的一侧。</p>
 */

test('折叠状态变化置位，aside 的 width 过渡落定后清回 false 且不重复上报', async (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const collapsed = ref(false);
  const events: boolean[] = [];
  const scope = effectScope();
  let slide!: SidebarSlideSignal;
  scope.run(() => {
    slide = useSidebarSlide(collapsed, sliding => events.push(sliding));
  });

  collapsed.value = true;
  await nextTick();
  assert.deepEqual(events, [true], '折叠状态一变就必须进入过渡信号');

  slide.settle();
  assert.deepEqual(events, [true, false], 'width 过渡落定后必须清回 false');
  slide.settle();
  assert.deepEqual(events, [true, false], '重复落定不得重复上报');
  scope.stop();
});

test('transitionend 缺席时兜底定时器清除，快速连点按最后一次变化重新计时', async (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const collapsed = ref(false);
  const events: boolean[] = [];
  const scope = effectScope();
  scope.run(() => useSidebarSlide(collapsed, sliding => events.push(sliding)));

  collapsed.value = true;
  await nextTick();
  collapsed.value = false;
  await nextTick();
  assert.deepEqual(events, [true], '过渡途中再切换不重复置位');

  t.mock.timers.tick(SIDEBAR_SLIDE_FALLBACK_MS - 1);
  assert.deepEqual(events, [true], '最后一次变化未满兜底时限不得提前清除');
  t.mock.timers.tick(1);
  assert.deepEqual(events, [true, false], 'transitionend 缺席时兜底定时器必须清除信号');
  scope.stop();
});

test('组件卸载（作用域销毁）补发清除，原生视图不会被留在停更态', async (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const collapsed = ref(false);
  const events: boolean[] = [];
  const scope = effectScope();
  scope.run(() => useSidebarSlide(collapsed, sliding => events.push(sliding)));

  collapsed.value = true;
  await nextTick();
  assert.deepEqual(events, [true]);
  scope.stop();
  assert.deepEqual(events, [true, false]);
});

test('侧栏过渡信号必须接到原生网页视图停更（防手动折叠时的弹动位移）', () => {
  const sidebar = read('../src/components/chat/Sidebar.vue');
  const chatView = read('../src/views/chat/ChatView.vue');
  const panel = read('../src/components/chat/FilePreviewPanel.vue');

  assert.match(sidebar, /useSidebarSlide\(\s*\(\) => props\.isCollapsed,/, '必须由折叠状态驱动过渡信号');
  assert.match(
    sidebar,
    /event\.target === asideRef\.value && event\.propertyName === 'width'/,
    '只认 aside 自己的 width 过渡落定（别的过渡事件也会冒泡到根节点）',
  );
  assert.match(chatView, /@slideChange="sidebarSliding = \$event"/, 'ChatView 必须接住侧栏的 slideChange');
  assert.match(chatView, /:layoutSliding="sidebarSliding"/, '侧栏过渡信号必须传给右侧预览面板');
  assert.match(
    panel,
    /\.file-preview-panel\.is-following-host \{ transition: none; \}/,
    '侧栏过渡期间面板宽度直接跟宿主走，不得再叠 240ms 追赶过渡',
  );
  assert.match(panel, /:sliding="nativePageSliding"/, '原生网页视图必须拿到停更信号');
  assert.match(
    panel,
    /const nativePageSliding = computed<boolean>\(\s*\(\) => isSliding\.value \|\| resizing\.value \|\| \(Boolean\(props\.layoutSliding\) && maximized\.value && isPageMode\.value\),\s*\);/,
    '侧栏过渡带动的最大化面板改宽必须纳入原生网页视图停更',
  );
});
