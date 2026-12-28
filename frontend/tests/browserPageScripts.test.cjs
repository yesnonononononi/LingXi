/**
 * 内置浏览器页面侧脚本（common.js / snapshot-lib.js / scroll.js / wait-observe.js）可执行单测。
 *
 * 直接在 Node 沙箱中执行真实脚本源码，覆盖现代 SPA 典型夹具：
 * 1. data-e2e / data-e2e-state 语义透传与无语义 cursor:pointer 卡片补采（且不重复采集继承子项）
 * 2. 祖先 opacity:0 / overflow:hidden 裁切过滤与 position:fixed 豁免
 * 3. SPA 内层滚动容器识别（snapshot.scroll 与 browser_scroll 单真源）
 * 4. 首屏 textExcerpt 优先视口主内容并跳过 footer 噪声
 * 5. browser_wait 的 urlContains 条件与播放计时微抖动容错（且不误判真实流式文本输出）
 */
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const PAGE_SCRIPTS_DIR = path.resolve(__dirname, '../src-tauri/page-scripts');
const SCRIPT_COMMON = fs.readFileSync(path.join(PAGE_SCRIPTS_DIR, 'common.js'), 'utf8');
const SCRIPT_SNAPSHOT_LIB = fs.readFileSync(path.join(PAGE_SCRIPTS_DIR, 'snapshot-lib.js'), 'utf8');
const SCRIPT_QUERY = fs.readFileSync(path.join(PAGE_SCRIPTS_DIR, 'query.js'), 'utf8');
const SCRIPT_SCROLL = fs.readFileSync(path.join(PAGE_SCRIPTS_DIR, 'scroll.js'), 'utf8');
const SCRIPT_WAIT_OBSERVE = fs.readFileSync(path.join(PAGE_SCRIPTS_DIR, 'wait-observe.js'), 'utf8');

class FakeTextNode {
  constructor(value, parentElement) {
    this.nodeType = 3;
    this.nodeValue = value;
    this.parentElement = parentElement;
  }
}

class FakeElement {
  constructor(tagName, opts = {}) {
    this.nodeType = 1;
    this.tagName = tagName.toUpperCase();
    this.id = opts.id || '';
    this.className = opts.className || '';
    this.attrs = {...(opts.attrs || {})};
    if (this.id) this.attrs.id = this.id;
    this.styleMap = {
      display: 'block',
      visibility: 'visible',
      opacity: '1',
      overflow: 'visible',
      overflowX: '',
      overflowY: '',
      position: 'static',
      cursor: 'auto',
      ...(opts.style || {}),
    };
    this.rect = {
      left: 0,
      top: 0,
      width: 100,
      height: 30,
      ...(opts.rect || {}),
    };
    this.rect.right = this.rect.left + this.rect.width;
    this.rect.bottom = this.rect.top + this.rect.height;
    this.scrollTop = opts.scrollTop || 0;
    this.scrollHeight = opts.scrollHeight != null ? opts.scrollHeight : this.rect.height;
    this.clientHeight = opts.clientHeight != null ? opts.clientHeight : this.rect.height;
    this.clientWidth = opts.clientWidth != null ? opts.clientWidth : this.rect.width;
    this.children = [];
    this.textNodes = [];
    this.parentElement = null;
    this.ownerDocument = null;
    this.isConnected = opts.isConnected !== false;
    this.disabled = Boolean(opts.disabled);
    this.value = opts.value;
    this.checked = Boolean(opts.checked);
    this.isContentEditable = Boolean(opts.isContentEditable);
    if (opts.text) {
      this.textNodes.push(new FakeTextNode(opts.text, this));
    }
  }

  appendChild(child) {
    child.parentElement = this;
    child.ownerDocument = this.ownerDocument;
    this.children.push(child);
    const setDoc = node => {
      node.ownerDocument = this.ownerDocument;
      for (const c of node.children) setDoc(c);
    };
    setDoc(child);
    return child;
  }

  getAttribute(name) {
    return Object.prototype.hasOwnProperty.call(this.attrs, name) ? this.attrs[name] : null;
  }

  hasAttribute(name) {
    return Object.prototype.hasOwnProperty.call(this.attrs, name);
  }

  getBoundingClientRect() {
    return {...this.rect};
  }

  get innerText() {
    const parts = [];
    for (const tn of this.textNodes) parts.push(tn.nodeValue);
    for (const c of this.children) {
      const t = c.innerText;
      if (t) parts.push(t);
    }
    return parts.join(' ').trim();
  }

  get textContent() {
    return this.innerText;
  }

  matches(selector) {
    return selector.split(',').some(part => matchSingleSelector(this, part.trim()));
  }

  closest(selector) {
    let cur = this;
    while (cur) {
      if (cur.matches(selector)) return cur;
      cur = cur.parentElement;
    }
    return null;
  }

  querySelectorAll(selector) {
    const out = [];
    const walk = node => {
      for (const child of node.children) {
        if (child.matches(selector)) out.push(child);
        walk(child);
      }
    };
    walk(this);
    return out;
  }

  querySelector(selector) {
    return this.querySelectorAll(selector)[0] || null;
  }

  scrollIntoView() {}
}

function matchSingleSelector(el, sel) {
  if (!sel || sel === '*') return true;
  if (sel === 'input:not([type="hidden"])') {
    return el.tagName === 'INPUT' && el.getAttribute('type') !== 'hidden';
  }
  if (sel === '[tabindex]:not([tabindex="-1"])') {
    return el.hasAttribute('tabindex') && el.getAttribute('tabindex') !== '-1';
  }
  const attrEq = sel.match(/^([a-z0-9_-]*)\[([a-z0-9_-]+)="([^"]*)"\]$/i);
  if (attrEq) {
    const [, tag, attr, val] = attrEq;
    if (tag && el.tagName !== tag.toUpperCase()) return false;
    return el.getAttribute(attr) === val;
  }
  const attrHas = sel.match(/^([a-z0-9_-]*)\[([a-z0-9_-]+)\]$/i);
  if (attrHas) {
    const [, tag, attr] = attrHas;
    if (tag && el.tagName !== tag.toUpperCase()) return false;
    return el.hasAttribute(attr);
  }
  if (sel.startsWith('#')) {
    return el.id === sel.slice(1);
  }
  if (sel.startsWith('.')) {
    return el.className.split(/\s+/).includes(sel.slice(1));
  }
  if (sel.includes(':')) {
    throw new SyntaxError('Unsupported pseudo-selector: ' + sel);
  }
  return el.tagName === sel.toUpperCase();
}

function createFakeDomEnv(opts = {}) {
  const viewportWidth = opts.viewportWidth || 1400;
  const viewportHeight = opts.viewportHeight || 740;
  const docEl = new FakeElement('html', {
    rect: {left: 0, top: 0, width: viewportWidth, height: viewportHeight},
    scrollHeight: opts.docScrollHeight != null ? opts.docScrollHeight : viewportHeight,
    clientHeight: viewportHeight,
  });
  const body = new FakeElement('body', {
    rect: {left: 0, top: 0, width: viewportWidth, height: viewportHeight},
    scrollHeight: opts.docScrollHeight != null ? opts.docScrollHeight : viewportHeight,
    clientHeight: viewportHeight,
  });
  const doc = {
    documentElement: docEl,
    body,
    scrollingElement: docEl,
    title: opts.title || '发现更多精彩视频 - 抖音搜索',
    defaultView: null,
    getElementById(id) {
      return body.querySelector('#' + id);
    },
    querySelectorAll(sel) {
      return body.querySelectorAll(sel);
    },
    querySelector(sel) {
      return body.querySelector(sel);
    },
    createTreeWalker(root) {
      const textList = [];
      const collect = node => {
        for (const tn of node.textNodes) textList.push(tn);
        for (const c of node.children) collect(c);
      };
      collect(root);
      let idx = -1;
      return {
        nextNode() {
          idx += 1;
          return idx < textList.length ? textList[idx] : null;
        },
      };
    },
  };
  docEl.ownerDocument = doc;
  body.ownerDocument = doc;
  docEl.appendChild(body);

  const win = {
    innerWidth: viewportWidth,
    innerHeight: viewportHeight,
    scrollY: 0,
    location: {href: opts.url || 'https://www.douyin.com/search/test'},
    document: doc,
    getComputedStyle(el) {
      return el.styleMap;
    },
  };
  doc.defaultView = win;

  const sandbox = {
    window: win,
    document: doc,
    NodeFilter: {SHOW_TEXT: 4},
    CSS: {escape: s => s},
    WeakRef,
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval,
    console,
  };
  sandbox.globalThis = sandbox;
  return {sandbox, doc, body, win};
}

async function runPageScript(sandbox, bodyScript, args = {}) {
  const code = `(async function (args) {\n${SCRIPT_COMMON}\n${bodyScript}\n})(${JSON.stringify(args)})`;
  return await vm.runInNewContext(code, sandbox);
}

test('snapshot captures data-e2e/state, supplemental pointer cards without duplicating children, and filters hidden SPA routes', async () => {
  const {sandbox, body} = createFakeDomEnv({
    url: 'https://www.douyin.com/search/liyitong?modal_id=7721758988445952169',
    docScrollHeight: 740,
  });

  // 页脚噪声（应被首屏 textExcerpt 跳过）
  const footer = new FakeElement('footer', {
    rect: {left: 0, top: 680, width: 1400, height: 50},
    text: '京ICP备16016397号-3 违法和不良信息举报',
  });
  body.appendChild(footer);

  // SPA 缓存的旧路由（opacity:0 容器，内部卡片不应被识别为可见）
  const cachedRoute = new FakeElement('div', {
    style: {opacity: '0'},
    rect: {left: 0, top: 80, width: 1200, height: 600},
  });
  cachedRoute.appendChild(new FakeElement('div', {
    style: {cursor: 'pointer'},
    rect: {left: 20, top: 100, width: 250, height: 300},
    text: '早100临榆炸鸡腿',
  }));
  body.appendChild(cachedRoute);

  // 折叠裁切容器（overflow:hidden 且高度 0，内部按钮不应可见）
  const clippedDrawer = new FakeElement('div', {
    style: {overflow: 'hidden', overflowY: 'hidden'},
    rect: {left: 0, top: 100, width: 300, height: 0},
  });
  clippedDrawer.appendChild(new FakeElement('button', {
    rect: {left: 10, top: 110, width: 80, height: 30},
    text: '隐藏按钮',
  }));
  body.appendChild(clippedDrawer);

  // 内层 SPA 滚动容器（body 不可滚，由该容器承担滚动）
  const scrollContainer = new FakeElement('div', {
    id: 'search-scroll',
    style: {overflowY: 'auto'},
    rect: {left: 100, top: 80, width: 1200, height: 640},
    scrollHeight: 3200,
    clientHeight: 640,
    scrollTop: 0,
  });
  body.appendChild(scrollContainer);

  // 无语义可点击视频卡片（外层 cursor:pointer，内层继承 pointer 不应重复采集）
  const card = new FakeElement('div', {
    className: 'search-result-card',
    style: {cursor: 'pointer'},
    rect: {left: 120, top: 120, width: 250, height: 380},
    text: '00:11 4212 无法对这张脸说出no',
  });
  card.appendChild(new FakeElement('div', {
    style: {cursor: 'pointer'},
    rect: {left: 130, top: 440, width: 200, height: 40},
    text: '子文案节点',
  }));
  scrollContainer.appendChild(card);

  // 抖音视频浮层点赞按钮（普通 div + data-e2e + data-e2e-state）
  const diggBtn = new FakeElement('div', {
    attrs: {'data-e2e': 'video-player-digg', 'data-e2e-state': 'video-player-is-digged'},
    style: {cursor: 'pointer'},
    rect: {left: 1340, top: 350, width: 36, height: 68},
    text: '4213',
  });
  body.appendChild(diggBtn);

  const snap = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {
    format: 'tree',
    maxItems: 60,
  });

  assert.equal(snap.scroll.atBottom, false, '应识别内层滚动容器而非误报文档触底');
  assert.equal(snap.scroll.height, 3200);
  assert.equal(snap.scroll.container, '#search-scroll');
  assert.equal(snap.elementCount, 2, `应仅采集点赞按钮与外层卡片共 2 项（不得重复采集继承 pointer 的子节点）:\n${snap.tree}`);
  assert.ok(snap.tree.includes('testid="video-player-digg"'), `应透传 data-e2e 语义:\n${snap.tree}`);
  assert.ok(snap.tree.includes('state="video-player-is-digged"'), `应透传 data-e2e-state:\n${snap.tree}`);
  assert.ok(snap.tree.includes('无法对这张脸说出no'), `应补采无语义 cursor:pointer 视频卡片:\n${snap.tree}`);
  assert.ok(!snap.tree.includes('早100临榆炸鸡腿'), `应过滤 opacity:0 旧路由节点:\n${snap.tree}`);
  assert.ok(!snap.tree.includes('隐藏按钮'), `应过滤 overflow:hidden 裁切节点:\n${snap.tree}`);
  assert.ok(!snap.textExcerpt.includes('京ICP备'), `首屏 textExcerpt 应跳过 footer 备案噪声: ${snap.textExcerpt}`);
  assert.ok(snap.textExcerpt.includes('无法对这张脸说出no'), `首屏 textExcerpt 应保留主内容: ${snap.textExcerpt}`);
});

test('browser_scroll scrolls inner SPA container when document root is non-scrollable', async () => {
  const {sandbox, body} = createFakeDomEnv({docScrollHeight: 740});
  const scrollContainer = new FakeElement('div', {
    id: 'spa-feed',
    style: {overflowY: 'auto'},
    rect: {left: 0, top: 60, width: 1200, height: 680},
    scrollHeight: 2400,
    clientHeight: 680,
    scrollTop: 0,
  });
  body.appendChild(scrollContainer);

  const res = await runPageScript(sandbox, SCRIPT_SCROLL, {direction: 'down', px: 500, selector: ''});
  assert.equal(res.ok, true);
  assert.equal(res.isDocumentScroll, false);
  assert.equal(res.scrollTop, 500);
  assert.equal(res.atBottom, false);
  assert.equal(scrollContainer.scrollTop, 500);
});

test('wait-observe matches urlContains for SPA route transition', async () => {
  const {sandbox, win} = createFakeDomEnv({
    url: 'https://www.douyin.com/search/liyitong',
  });
  setTimeout(() => {
    win.location.href = 'https://www.douyin.com/search/liyitong?modal_id=7721758988445952169';
  }, 60);

  const res = await runPageScript(sandbox, SCRIPT_WAIT_OBSERVE, {
    rawSelector: '',
    rawText: '',
    rawUrlContains: 'modal_id=',
    stableMs: 0,
    returnText: false,
    timeoutMs: 2000,
  });
  assert.equal(res.matched, true);
  assert.ok(res.url.includes('modal_id=7721758988445952169'));
});

test('wait-observe stableMs ignores minor playback timer ticks on whole-body wait but still waits for streaming text', async () => {
  // 场景 1：视频播放页计时每秒递增（00:01 -> 00:02 -> 00:03），整页 stableMs 应按时稳定而非耗满超时
  const env1 = createFakeDomEnv();
  const timerEl = new FakeElement('div', {text: '视频标题 00:01 / 00:17'});
  env1.body.appendChild(timerEl);
  let sec = 1;
  const ticker = setInterval(() => {
    sec += 1;
    timerEl.textNodes[0].nodeValue = `视频标题 00:0${sec} / 00:17`;
  }, 60);

  try {
    const res = await runPageScript(env1.sandbox, SCRIPT_WAIT_OBSERVE, {
      rawSelector: '',
      rawText: '',
      rawUrlContains: '',
      stableMs: 220,
      returnText: false,
      timeoutMs: 1500,
    });
    assert.equal(res.matched, true);
    assert.equal(res.settled, true, '纯播放计时抖动不应导致 settled=false');
    assert.equal(res.minorTickerIgnored, true);
  } finally {
    clearInterval(ticker);
  }

  // 场景 2：真实流式文本持续输出（文字递增），必须等待输出停止后才稳定
  const env2 = createFakeDomEnv();
  const streamEl = new FakeElement('div', {text: '开始回答：'});
  env2.body.appendChild(streamEl);
  const chunks = ['第一段分析内容，', '第二段核心结论，', '最终完整总结。'];
  let idx = 0;
  const startedAt = Date.now();
  const streamer = setInterval(() => {
    if (idx < chunks.length) {
      streamEl.textNodes[0].nodeValue += chunks[idx++];
    } else {
      clearInterval(streamer);
    }
  }, 80);

  try {
    const res = await runPageScript(env2.sandbox, SCRIPT_WAIT_OBSERVE, {
      rawSelector: '',
      rawText: '',
      rawUrlContains: '',
      stableMs: 180,
      returnText: true,
      timeoutMs: 2000,
    });
    const elapsed = Date.now() - startedAt;
    assert.equal(res.matched, true);
    assert.equal(res.settled, true);
    assert.ok(res.textExcerpt.includes('最终完整总结'), `应等到流式输出结束: ${res.textExcerpt}`);
    assert.ok(elapsed >= 350, `不应在流式文本完成前提前结束 (${elapsed}ms)`);
  } finally {
    clearInterval(streamer);
  }
});

test('lxIsVisible exempts position:absolute escaping static overflow:hidden ancestor, while still clipping inside positioned ancestor', async () => {
  const {sandbox, body} = createFakeDomEnv({docScrollHeight: 740});
  const staticClip = new FakeElement('div', {
    style: {overflow: 'hidden', overflowY: 'hidden', position: 'static'},
    rect: {left: 0, top: 0, width: 400, height: 300},
  });
  const escapedTip = new FakeElement('div', {
    id: 'escaped-tip',
    style: {position: 'absolute'},
    rect: {left: 500, top: 320, width: 160, height: 40},
    text: '悬浮提示',
  });
  staticClip.appendChild(escapedTip);
  body.appendChild(staticClip);

  const relativeClip = new FakeElement('div', {
    style: {overflow: 'hidden', overflowY: 'hidden', position: 'relative'},
    rect: {left: 0, top: 0, width: 400, height: 0},
  });
  const clippedTip = new FakeElement('div', {
    id: 'clipped-tip',
    style: {position: 'absolute'},
    rect: {left: 10, top: 20, width: 100, height: 30},
    text: '被定位容器裁切',
  });
  relativeClip.appendChild(clippedTip);
  body.appendChild(relativeClip);

  const visibleEscaped = await runPageScript(sandbox, "return lxIsVisible(document.getElementById('escaped-tip'));");
  const visibleClipped = await runPageScript(sandbox, "return lxIsVisible(document.getElementById('clipped-tip'));");
  assert.equal(visibleEscaped, true, 'static overflow:hidden 不应裁切绝对定位后代');
  assert.equal(visibleClipped, false, 'relative overflow:hidden 作为包含块应裁切零高度越界后代');
});

test('lxResolveScrollRoot prefers large inner SPA scroll container even when document root overflows by a few pixels', async () => {
  const {sandbox, body} = createFakeDomEnv({docScrollHeight: 743});
  const feed = new FakeElement('div', {
    id: 'feed',
    style: {overflowY: 'auto'},
    rect: {left: 0, top: 40, width: 1200, height: 700},
    scrollHeight: 2400,
    clientHeight: 700,
    scrollTop: 0,
  });
  body.appendChild(feed);

  const snap = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {format: 'tree', maxItems: 20});
  assert.equal(snap.scroll.container, '#feed');
  assert.equal(snap.scroll.height, 2400);
});

test('wait-observe does not misclassify streaming appended digits as ticker jitter', async () => {
  const env = createFakeDomEnv();
  const el = new FakeElement('div', {text: '共计'});
  env.body.appendChild(el);
  const chunks = ['1', '2', '3', '4', '5', '6', '7', '8'];
  let i = 0;
  const startedAt = Date.now();
  const timer = setInterval(() => {
    if (i < chunks.length) {
      el.textNodes[0].nodeValue += chunks[i++];
    } else {
      clearInterval(timer);
    }
  }, 60);
  try {
    const res = await runPageScript(env.sandbox, SCRIPT_WAIT_OBSERVE, {
      rawSelector: '',
      rawText: '',
      rawUrlContains: '',
      stableMs: 180,
      returnText: true,
      timeoutMs: 2000,
    });
    const elapsed = Date.now() - startedAt;
    assert.ok(elapsed >= 350, `数字流式追加不应提前 settled (${elapsed}ms)`);
    assert.ok((res.textExcerpt || '').includes('12345678'), `应返回完整数字流: ${res.textExcerpt}`);
  } finally {
    clearInterval(timer);
  }
});

test('snapshot deduplicates outer cursor:pointer card when inner data-e2e control is already captured', async () => {
  const {sandbox, body} = createFakeDomEnv();
  const card = new FakeElement('div', {
    className: 'video-card',
    style: {cursor: 'pointer'},
    rect: {left: 100, top: 100, width: 260, height: 380},
    text: '卡片标题 视频描述',
  });
  card.appendChild(new FakeElement('div', {
    attrs: {'data-e2e': 'card-action'},
    style: {cursor: 'auto'},
    rect: {left: 120, top: 300, width: 60, height: 24},
    text: '点赞',
  }));
  body.appendChild(card);

  const snap = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {format: 'tree', maxItems: 30});
  assert.equal(snap.elementCount, 1, `不应同时采集外层卡片与内层 data-e2e 子项:\n${snap.tree}`);
  assert.ok(snap.tree.includes('testid="card-action"'));
});

test('snapshot resolves standard ARIA pressed/current/data-state and unifies single-control thin wrappers across frameworks', async () => {
  const {sandbox, body} = createFakeDomEnv();

  // X / React Native Web / Semi 常见模式：外层 tabindex="0" 薄包装 + 内层语义控件
  const wrapper = new FakeElement('div', {
    attrs: {tabindex: '0'},
    rect: {left: 100, top: 100, width: 40, height: 60},
  });
  wrapper.appendChild(new FakeElement('div', {
    attrs: {'data-testid': 'like', 'aria-pressed': 'true', 'data-state': 'active'},
    rect: {left: 100, top: 100, width: 40, height: 60},
    text: '1.2K',
  }));
  body.appendChild(wrapper);

  // 标准 WAI-ARIA 导航当前项（aria-current="page"）
  body.appendChild(new FakeElement('a', {
    attrs: {href: '/home', 'aria-current': 'page'},
    rect: {left: 10, top: 20, width: 80, height: 30},
    text: 'Home',
  }));

  // 多控件容器不得从子控件串味借用 testid/pressed
  const toolbar = new FakeElement('div', {
    attrs: {tabindex: '0'},
    rect: {left: 200, top: 100, width: 200, height: 40},
  });
  toolbar.appendChild(new FakeElement('button', {
    attrs: {'data-testid': 'btn-a', 'aria-pressed': 'true'},
    rect: {left: 200, top: 100, width: 60, height: 40},
    text: 'A',
  }));
  toolbar.appendChild(new FakeElement('button', {
    attrs: {'data-testid': 'btn-b'},
    rect: {left: 270, top: 100, width: 60, height: 40},
    text: 'B',
  }));
  body.appendChild(toolbar);

  const snap = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {format: 'tree', maxItems: 30});
  const lines = snap.tree.split('\n');
  const likeLine = lines.find(l => l.includes('"1.2K"'));
  assert.ok(likeLine, `应输出包装控件行:\n${snap.tree}`);
  assert.ok(likeLine.includes('testid="like"'), `薄包装层应汇聚子控件 testid: ${likeLine}`);
  assert.ok(likeLine.includes('pressed'), `薄包装层应汇聚 aria-pressed=true: ${likeLine}`);
  assert.ok(likeLine.includes('state="active"'), `薄包装层应汇聚 data-state: ${likeLine}`);
  assert.ok(lines.some(l => l.includes('"Home"') && l.includes('current="page"')), `应输出 aria-current:\n${snap.tree}`);

  const toolbarLine = lines.find(l => l.includes('"A B"'));
  if (toolbarLine) {
    assert.ok(!toolbarLine.includes('testid="btn-a"'), `多控件容器不得借用子按钮 testid: ${toolbarLine}`);
  }
});

test('snapshot prioritizes main-content pointer cards over header/nav chrome and flags invalid CSS selectors', async () => {
  const {sandbox, body} = createFakeDomEnv();
  const nav = new FakeElement('nav', {rect: {left: 0, top: 0, width: 200, height: 700}});
  for (let i = 0; i < 30; i++) {
    nav.appendChild(new FakeElement('div', {
      style: {cursor: 'pointer'},
      rect: {left: 10, top: i * 22, width: 160, height: 20},
      text: `NavItem-${i}`,
    }));
  }
  body.appendChild(nav);

  const main = new FakeElement('main', {rect: {left: 220, top: 0, width: 1000, height: 700}});
  main.appendChild(new FakeElement('article', {
    style: {cursor: 'pointer'},
    rect: {left: 240, top: 40, width: 500, height: 180},
    text: 'Primary Feed Card',
  }));
  body.appendChild(main);

  // maxItems=20 远小于 nav 中的 30 项，但 main 中的卡片仍应优先进入快照
  const snap = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {format: 'tree', maxItems: 20});
  assert.ok(snap.tree.includes('Primary Feed Card'), `主内容区卡片不应被导航栏挤出:\n${snap.tree}`);

  // 非标准 CSS 伪选择器（如 Playwright :has-text）应返回 invalidSelector=true
  const bad = await runPageScript(sandbox, `${SCRIPT_SNAPSHOT_LIB}\n${SCRIPT_QUERY}`, {
    customSelector: 'div:has-text("Primary")',
    format: 'tree',
  });
  assert.equal(bad.ok, false);
  assert.equal(bad.invalidSelector, true);
});
