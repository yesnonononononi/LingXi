'use strict';
/**
 * 打开网页的落点判定：空白标签复用 → 同址复用 → 新开。
 *
 * <p>守护两条被用户点名过的行为：</p>
 * <ul>
 *   <li>打开新网页不能把用户正在看的页面顶掉 —— 空白标签要复用，非空白才新开；</li>
 *   <li>agent 反复 navigate 同一个地址不能把同一页面叠成一排标签。</li>
 * </ul>
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const {resolveOpenTarget} = require('../electron/browser-open-target.cjs');

/** 最小标签状态：只需要 url 与 activeTabId 参与判定。 */
function makeState(tabs) {
  return {
    tabs: new Map(tabs.map(tab => [tab.id, tab])),
    activeTabId: tabs[0] ? tabs[0].id : '',
    created: [],
  };
}

function makeCreateTab(state) {
  return owner => {
    const tab = {id: `new-${owner.created.length + 1}`, url: ''};
    owner.tabs.set(tab.id, tab);
    owner.activeTabId = tab.id;
    owner.created.push(tab.id);
    return tab;
  };
}

test('空白标签直接承载：不新开，也不留一条空页', () => {
  const state = makeState([{id: 't1', url: ''}]);

  const target = resolveOpenTarget(state, 'https://a.test/', makeCreateTab(state));

  assert.equal(target.id, 't1');
  assert.equal(state.created.length, 0, '空白标签可复用，不该新建');
});

test('当前标签已经是目标地址：原地返回，不再叠一个', () => {
  const state = makeState([{id: 't1', url: 'https://a.test/'}]);

  const target = resolveOpenTarget(state, 'https://a.test/', makeCreateTab(state));

  assert.equal(target.id, 't1');
  assert.equal(state.created.length, 0);
});

test('后台已有同地址标签：激活它而不是新建（同一页面永不叠加）', () => {
  const state = makeState([
    {id: 't1', url: 'https://other.test/'},
    {id: 't2', url: 'https://a.test/'},
  ]);

  const target = resolveOpenTarget(state, 'https://a.test/', makeCreateTab(state));

  assert.equal(target.id, 't2', '应复用已开着的那条同址标签');
  assert.equal(state.activeTabId, 't2', '复用的同时要激活，用户才看得到');
  assert.equal(state.created.length, 0);
});

test('用户正在看别的页面：新开一个，不顶掉当前内容', () => {
  const state = makeState([{id: 't1', url: 'https://user.test/'}]);

  const target = resolveOpenTarget(state, 'https://a.test/', makeCreateTab(state));

  assert.notEqual(target.id, 't1', '非空白且不同址时必须新开，不能覆盖用户正在浏览的页面');
  assert.equal(state.created.length, 1);
  assert.equal(target.url, '', '新建只给空壳，导航由调用方发起');
});

test('连续打开同一地址多次：始终只有一个标签承载它', () => {
  const state = makeState([{id: 't1', url: 'https://user.test/'}]);
  const createTab = makeCreateTab(state);

  const first = resolveOpenTarget(state, 'https://a.test/', createTab);
  first.url = 'https://a.test/';
  const second = resolveOpenTarget(state, 'https://a.test/', createTab);
  const third = resolveOpenTarget(state, 'https://a.test/', createTab);

  assert.equal(first.id, second.id);
  assert.equal(second.id, third.id);
  assert.equal(state.created.length, 1, '重复打开同一地址只能建过 1 个标签');
});
