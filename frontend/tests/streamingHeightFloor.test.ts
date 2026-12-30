import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {createRenderer, nextTick, ref, shallowRef} from 'vue';
import {useStreamingHeightFloor} from '../src/composables/useStreamingHeightFloor';

function mountFloor(t: test.TestContext, initialActive = true) {
  const observers: Array<{callback: () => void; targets: Set<unknown>}> = [];
  const savedDescriptor = Object.getOwnPropertyDescriptor(globalThis, 'ResizeObserver');
  (globalThis as Record<string, unknown>).ResizeObserver = class {
    targets = new Set<unknown>();
    callback: () => void;
    constructor(callback: () => void) {
      this.callback = callback;
      observers.push(this);
    }
    observe(target: unknown) {
      this.targets.add(target);
    }
    disconnect() {
      this.targets.clear();
    }
  };

  let measuredWidth = 640;
  let measuredHeight = 100;
  const fakeEl = {
    get clientWidth() {
      return measuredWidth;
    },
    getBoundingClientRect() {
      return {
        top: 0,
        left: 0,
        width: measuredWidth,
        right: measuredWidth,
        height: measuredHeight,
        bottom: measuredHeight,
      };
    },
  } as unknown as HTMLElement;

  const target = shallowRef<HTMLElement | null>(fakeEl);
  const active = ref(initialActive);
  let api!: ReturnType<typeof useStreamingHeightFloor>;

  const renderer = createRenderer({
    createComment: () => ({}),
    insert() {},
    remove() {},
    parentNode: () => null,
    nextSibling: () => null,
    createElement: () => ({}),
    createText: () => ({}),
    setText() {},
    setElementText() {},
    patchProp() {},
  });

  const app = renderer.createApp({
    setup() {
      api = useStreamingHeightFloor({
        target,
        active: () => active.value,
      });
      return () => null;
    },
  });
  app.mount({});

  t.after(() => {
    app.unmount();
    if (savedDescriptor) Object.defineProperty(globalThis, 'ResizeObserver', savedDescriptor);
    else delete (globalThis as Record<string, unknown>).ResizeObserver;
  });

  const triggerResize = () => {
    for (const observer of observers) {
      if (observer.targets.size > 0) observer.callback();
    }
  };

  return {
    api,
    active,
    target,
    observers,
    setSize(width: number, height: number) {
      measuredWidth = width;
      measuredHeight = height;
      triggerResize();
    },
  };
}

test('流式期间高度先增后缩时维持单调最小高度底线，列宽变化或流式结束立即释放', async t => {
  const ctx = mountFloor(t, true);
  await nextTick();
  assert.equal(ctx.api.floorHeight.value, 100);
  assert.deepEqual(ctx.api.style.value, {minHeight: '100px'});

  // 模拟长链接/未闭合语法撑高到 148px，随后闭合回缩到 124px
  ctx.setSize(640, 148.2);
  assert.equal(ctx.api.floorHeight.value, 149);
  ctx.setSize(640, 124);
  assert.equal(ctx.api.floorHeight.value, 149, '流式期间高度回缩不得拉低最小高度底线');
  assert.deepEqual(ctx.api.style.value, {minHeight: '149px'});

  // 列宽变化时释放旧底线，避免重新折行后被旧高度锁住
  ctx.setSize(800, 110);
  assert.equal(ctx.api.floorHeight.value, 0, '列宽变化时必须立即归零释放旧底线');
  assert.equal(ctx.api.style.value, undefined);

  // 新宽度下继续维持单调底线
  ctx.setSize(800, 110);
  assert.equal(ctx.api.floorHeight.value, 110);

  // 流式结束或内容清空：立即释放并断开观察
  ctx.active.value = false;
  await nextTick();
  assert.equal(ctx.api.floorHeight.value, 0);
  assert.equal(ctx.api.style.value, undefined);
  assert.ok(ctx.observers.every(obs => obs.targets.size === 0), '退出流式后必须断开 ResizeObserver');
});

test('流式高度底线统一收口在 MarkdownRenderer，覆盖 process-text 与正文且 MessageBodyDefault 不再重复维护', () => {
  const rendererSource = fs.readFileSync(
    new URL('../src/components/chat/MarkdownRenderer.vue', import.meta.url),
    'utf8',
  );
  assert.match(rendererSource, /useStreamingHeightFloor/, 'MarkdownRenderer 必须接入共享流式高度底线');
  assert.match(rendererSource, /streamingFloorStyle/, 'MarkdownRenderer 外层容器必须绑定流式最小高度样式');

  const bodySource = fs.readFileSync(
    new URL('../src/components/chat/MessageBodyDefault.vue', import.meta.url),
    'utf8',
  );
  assert.doesNotMatch(bodySource, /streamingHeightFloor/, 'MessageBodyDefault 不得再保留重复且流式期未挂载的独立高度底线');
});
