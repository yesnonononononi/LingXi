const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { nextTick, h, ref } = require('vue');
const harness = require('./support/chatProcessHarness.cjs');
const { find, mountComponent } = harness;

const readSrc = rel => fs.readFileSync(path.resolve(__dirname, '..', rel), 'utf8');

const MarkdownTable = harness.componentFromSrc('components/chat/MarkdownTable.vue', {
  compileId: 'markdown-table-expand',
});

test('MarkdownTable 默认收起、点击切换展开与还原，并保留键盘可滚动区域属性', async t => {
  const root = mountComponent(t, {
    setup() {
      // 展开态由宿主持有：MarkdownContent 就是这么把状态留给「第几个表格」的。
      const expanded = ref(false);
      return () => h(MarkdownTable, {
        expanded: expanded.value,
        onToggle: value => { expanded.value = value; },
      }, {
        default: () => h('table', [
          h('thead', [h('tr', [h('th', '列A'), h('th', '列B')])]),
          h('tbody', [h('tr', [h('td', '值1'), h('td', '值2')])]),
        ]),
      });
    },
  }, {});

  const wrapper = find(root, node => typeof node.props?.class === 'string' && node.props.class.includes('lx-md-table'));
  const toggle = find(root, node => node.props?.['data-testid'] === 'markdown-table-expand-toggle');
  const scroll = find(root, node => typeof node.props?.class === 'string' && node.props.class.includes('lx-md-table__scroll'));
  const table = find(root, node => node.tag === 'table');

  assert.ok(wrapper, '必须渲染 .lx-md-table 外层容器');
  assert.ok(toggle, '必须渲染右上角收展按钮');
  assert.ok(scroll, '必须渲染 .lx-md-table__scroll 横向滚动区');
  assert.ok(table, '插槽内的 <table> 必须正常渲染');

  assert.equal(scroll.props.tabindex, '0', '滚动区必须可键盘聚焦');
  assert.equal(scroll.props.role, 'region', '滚动区必须声明 role="region"');
  assert.ok(String(scroll.props['aria-label'] || '').length > 0, '滚动区必须有可读的 aria-label');

  assert.ok(!wrapper.props.class.includes('is-expanded'), '初始状态应为收起');
  assert.equal(toggle.props['aria-expanded'], false);
  assert.equal(toggle.props.title, '展开表格宽度');

  toggle.props.onClick({ stopPropagation() {} });
  await nextTick();

  assert.ok(wrapper.props.class.includes('is-expanded'), '点击后应加上 is-expanded 类');
  assert.equal(toggle.props['aria-expanded'], true);
  assert.equal(toggle.props.title, '还原表格宽度');

  toggle.props.onClick({ stopPropagation() {} });
  await nextTick();

  assert.ok(!wrapper.props.class.includes('is-expanded'), '再次点击后应还原为收起');
  assert.equal(toggle.props['aria-expanded'], false);
});

test('MarkdownContent 将 <table> 包进 MarkdownTable，且 CSS 与画布容器契约完备', () => {
  const contentSrc = readSrc('src/components/chat/MarkdownContent.ts');
  const listSrc = readSrc('src/components/chat/ChatMessageList.vue');
  const cssSrc = readSrc('src/styles/markdown.css');

  assert.match(contentSrc, /import\s+MarkdownTable\s+from\s+['"]\.\/MarkdownTable\.vue['"]/, 'MarkdownContent 必须引入 MarkdownTable');
  assert.match(contentSrc, /node\.localName\s*===\s*['"]table['"]/, 'MarkdownContent 必须拦截 table 节点并包进 MarkdownTable');

  assert.match(listSrc, /['"]lx-chat-canvas['"]\s*:\s*!compact/, 'ChatMessageList 非 compact 模式下必须挂 .lx-chat-canvas');

  assert.match(cssSrc, /\.lx-chat-canvas\s*\{[\s\S]*?container:\s*lx-chat-canvas\s*\/\s*inline-size;/, '必须声明命名 inline-size 容器');
  assert.match(cssSrc, /@container\s+lx-chat-canvas\s*\(min-width:\s*58rem\)/, '必须通过容器宽度门控展开能力');
  assert.match(cssSrc, /\.markdown-body:not\(\.markdown-body--thinking\)\s+\.lx-md-table\.is-expanded/, '必须排除思考过程窄容器的横向破框');
  assert.match(cssSrc, /\.markdown-body\s+\.lx-md-table\s+table\s*\{[\s\S]*?display:\s*table;/, '包裹内的 table 必须恢复 display: table 以撑满展开宽度');
});
