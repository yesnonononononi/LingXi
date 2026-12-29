const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const source = fs.readFileSync(
  path.resolve(__dirname, '../src/components/common/CollapseTransition.vue'),
  'utf8'
);

/** 取出某个选择器的样式块；取不到返回 null（用于金丝雀对照）。 */
function ruleBlock(selector) {
  const escaped = selector.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const match = new RegExp(escaped + '\\s*\\{([^}]*)\\}').exec(source);
  return match ? match[1] : null;
}

test('折叠动画的裁剪方式必须是 clip-path，不能建立 BFC', () => {
  // 金丝雀：先证明解析器确实能命中样式块，否则下面的断言在「选择器改名」时会假绿。
  for (const selector of ['.collapse-transition-enter-active', '.collapse-transition-leave-active']) {
    assert.notEqual(ruleBlock(selector), null, `未解析到 ${selector} 样式块，断言不成立`);
  }
});

test('enter-active 用 clip-path 裁剪且必须 overflow: clip 兜住子树溢出（禁止 BFC overflow）', () => {
  const block = ruleBlock('.collapse-transition-enter-active');
  assert.match(block, /clip-path\s*:/, '.collapse-transition-enter-active 应使用 clip-path 裁剪溢出内容');

  // 只靠 clip-path 时，enter 首帧高度为 0 但子树已撑开祖先 scrollHeight，
  // 底部吸底会当帧瞬跳。overflow: clip 兜住溢出且不建 BFC，不污染 scrollHeight 测量。
  assert.match(
    block,
    /overflow\s*:\s*clip\b/,
    '.collapse-transition-enter-active 必须写 overflow: clip，兜住子树溢出（否则底部展开会瞬跳）'
  );

  // overflow: hidden/scroll/auto 会让折叠块在动画期间变成 BFC，块内子元素的上下 margin 不再塌陷，
  // 导致 onEnter 量到的 scrollHeight 比稳态多出 margin，展开末尾回落弹跳。
  assert.doesNotMatch(
    block,
    /overflow\s*:\s*(?:hidden|scroll|auto)\b/,
    '.collapse-transition-enter-active 只能用 overflow: clip；hidden/scroll/auto 会建立 BFC'
  );
});

test('leave-active 必须 overflow: clip 兜住子树溢出', () => {
  const block = ruleBlock('.collapse-transition-leave-active');
  assert.match(block, /clip-path\s*:/, '.collapse-transition-leave-active 应使用 clip-path 裁剪溢出内容');

  // 只靠 clip-path 时，leave 动画把元素高度缩到 0，子树仍是自然高度且继续参与祖先的
  // scrollHeight 计算；Transition 结束摘掉元素的那一刻这份溢出瞬间消失（实测单帧 128px），
  // 吸底逻辑同帧拽 scrollTop，整条消息列表「瞬一下」。overflow: clip 把子树挡进元素的
  // 溢出裁剪区，scrollHeight 随动画平滑下降，摘元素时不再突降。
  assert.match(
    block,
    /overflow\s*:\s*clip\b/,
    '.collapse-transition-leave-active 必须写 overflow: clip，兜住子树溢出（否则收束结束会掉 scrollHeight）'
  );

  // hidden 同样能兜住溢出，但会建 BFC：块内 margin 不再塌陷（实测内部溢出 244→252px），
  // 收起开始时内容先位移、底部还被裁掉一截。clip 不建 BFC，实测与不写 overflow 完全一致。
  assert.doesNotMatch(
    block,
    /overflow\s*:\s*(?:hidden|scroll|auto)\b/,
    '.collapse-transition-leave-active 只能用 overflow: clip；hidden/scroll/auto 会建立 BFC'
  );
});

test('CollapseTransition 支持 disabled 同步收起，且整轮自动收束禁用过渡动画', () => {
  assert.match(source, /disabled\?:\s*boolean/, 'CollapseTransition 应暴露 disabled prop');
  assert.match(source, /:css="!props\.disabled"/, 'disabled 时必须关闭 CSS 过渡');
  assert.match(source, /v-bind="transitionHooks"/, 'disabled 时必须省略 JS 钩子，避免 BaseTransition 等待 done');
  assert.match(source, /props\.disabled\s*\?\s*\{\}/, 'disabled 时 transitionHooks 必须返回空对象');

  const messageItemSource = fs.readFileSync(
    path.resolve(__dirname, '../src/components/chat/ChatMessageItem.vue'),
    'utf8'
  );
  assert.match(
    messageItemSource,
    /<CollapseTransition\s+:disabled="!wholeProcessAnimated"[^>]*>\s*<div[^>]*data-testid="whole-process-content"/,
    '整轮过程自动收束（processExpansion === null）必须禁用过渡动画，避免上方缩高带动正文从下方冲入'
  );
  assert.match(
    messageItemSource,
    /const wholeProcessAnimated = computed\(\(\) => processExpansion\.value !== null\)/,
    '过渡动画判据只有一条：手动收起（processExpansion 非 null）才动画，模板绑定与置位判据共用它'
  );
});

test('CollapseTransition 展开目标高度计入 border-box 下的目标 padding，避免尾端硬跳', () => {
  const beforeEnterIdx = source.indexOf('const onBeforeEnter');
  const enterIdx = source.indexOf('const onEnter');
  const afterEnterIdx = source.indexOf('const onAfterEnter');
  assert.ok(beforeEnterIdx >= 0 && enterIdx > beforeEnterIdx && afterEnterIdx > enterIdx);

  const beforeEnterBody = source.slice(beforeEnterIdx, enterIdx);
  const enterBody = source.slice(enterIdx, afterEnterIdx);

  // onBeforeEnter 必须在把 paddingTop 清零前采集 getComputedStyle 的目标 padding
  const csIdx = beforeEnterBody.indexOf('getComputedStyle(elem)');
  const zeroPadIdx = beforeEnterBody.indexOf("elem.style.paddingTop = '0px'");
  assert.ok(csIdx >= 0 && zeroPadIdx > csIdx, 'onBeforeEnter 必须在清零 paddingTop 之前读取目标 padding');

  // onEnter 必须在恢复 paddingTop 前量取纯内容 scrollHeight，再叠加目标 extra
  const scrollIdx = enterBody.indexOf('elem.scrollHeight');
  const restorePadIdx = enterBody.indexOf('elem.style.paddingTop =');
  assert.ok(scrollIdx >= 0 && restorePadIdx > scrollIdx, 'onEnter 必须在恢复 paddingTop 前读取纯内容 scrollHeight');
  assert.match(enterBody, /contentHeight \+ extra/, 'border-box 下目标高度必须叠加目标 padding/border');
});
