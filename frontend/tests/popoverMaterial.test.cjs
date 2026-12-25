const assert = require('node:assert/strict');
const test = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const {parse} = require('@vue/compiler-sfc');
const {baseParse, NodeTypes} = require('@vue/compiler-dom');

const SRC = path.resolve(__dirname, '../src');
/** 令牌真源与材质实现：只有这几处可以直接写浮层材质令牌。 */
const MATERIAL_OWNERS = [
  path.join(SRC, 'style.css'),
  path.join(SRC, 'theme', 'tokens.css'),
  path.join(SRC, 'theme', 'tokens.ts'),
  path.join(SRC, 'extensions', 'theme', 'tokens.source.ts'),
];

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    if (entry.name === 'node_modules' || entry.name.startsWith('.')) continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full, out);
    else if (/\.(vue|ts|css)$/.test(entry.name)) out.push(full);
  }
  return out;
}

const files = walk(SRC).map(file => ({file, source: fs.readFileSync(file, 'utf8')}));
const relative = file => path.relative(SRC, file).replace(/\\/g, '/');

/**
 * 浮层材质单一入口守卫。
 *
 * <p>三条口径，缺一条就会退回「人工对齐」：</p>
 * <ol>
 *   <li>材质只在 `style.css` 的两个 utility 里定义（背景 + 背景滤镜 + 层次阴影一次给全）；</li>
 *   <li>业务组件不得直接引用浮层材质令牌 —— 想自拼浮层就得引令牌，引不到就只能挂 utility 类；</li>
 *   <li>已知浮层的每个出口都真的挂了 utility（新增浮层要在这里补一行）。</li>
 * </ol>
 */
test('浮层材质单一入口：令牌只在 utility 里消费，业务组件一律挂类', () => {
  const styleSource = fs.readFileSync(path.join(SRC, 'style.css'), 'utf8');
  const block = name => {
    const start = styleSource.indexOf(`@utility ${name} {`);
    assert.ok(start >= 0, `style.css 必须定义 @utility ${name}`);
    return styleSource.slice(start, styleSource.indexOf('}', start));
  };
  const material = block('lx-material-popover');
  assert.match(material, /background:\s*var\(--lx-popover-surface\)/, '材质必须自带浮层底色');
  assert.match(material, /-webkit-backdrop-filter:\s*var\(--lx-material-popover-backdrop/, '材质必须自带背景滤镜（Safari 前缀）');
  assert.match(material, /[^-]backdrop-filter:\s*var\(--lx-material-popover-backdrop/, '材质必须自带背景滤镜');
  assert.match(material, /box-shadow:\s*var\(--lx-material-popover-elevation\)/, '材质必须自带层次阴影');

  const flat = block('lx-material-popover-flat');
  assert.match(flat, /background:\s*var\(--lx-popover-surface\)/, '无阴影变体同样走浮层底色');
  assert.match(flat, /backdrop-filter:\s*var\(--lx-material-popover-backdrop/, '无阴影变体同样走背景滤镜');
  assert.doesNotMatch(flat, /box-shadow/, '无阴影变体唯一差别就是不带阴影');
});

test('浮层材质单一入口：禁止绕过 utility 直接引材质令牌 / 中转变量 / 硬编码模糊', () => {
  // `--gs-shadow` 是 LxSelect 的历史中转变量，容易被误认为另一套材质来源，一并禁掉。
  const FORBIDDEN = [
    '--lx-popover-surface',
    '--lx-material-popover-backdrop',
    '--lx-material-popover-elevation',
    '--gs-menu-surface',
    '--gs-shadow',
    'bg-lx-popover-surface',
    'shadow-[var(--lx-material-popover-elevation)]',
  ];
  const offenders = [];
  for (const {file, source} of files) {
    if (MATERIAL_OWNERS.includes(file)) continue;
    for (const needle of FORBIDDEN) {
      if (!source.includes(needle)) continue;
      const line = source.slice(0, source.indexOf(needle)).split('\n').length;
      offenders.push(`${relative(file)}:${line} ${needle}`);
    }
  }
  assert.deepEqual(offenders, [], `浮层材质只能通过 lx-material-popover 类消费，以下位置绕过了入口:\n${offenders.join('\n')}`);
});

test('浮层材质单一入口：已知浮层出口全部挂上 utility', () => {
  const expected = {
    'components/chat/AskAiPopover.vue': 1,
    'components/chat/ChatInputAccessMenu.vue': 1,
    // 思考强度控件已从输入区抽成独立浮层出口（ChatInputEffortControl.vue），计数随之从 2 降到 1
    'components/chat/ChatInputArea.vue': 1,
    'components/chat/ChatInputContextUsage.vue': 1,
    'components/chat/ChatInputEffortControl.vue': 1,
    'components/chat/ChatInputFileMentionMenu.vue': 1,
    'components/chat/ChatInputModelSelector.vue': 1,
    'components/chat/ChatInputPlusMenu.vue': 2,
    'components/chat/ChatRadialActions.vue': 1,
    'components/chat/CodeLineMenu.vue': 1,
    // 一级主机切换面板 + 二级 SSH 主机搜索子菜单各自挂一次浮层材质
    'components/chat/HostSwitcher.vue': 2,
    'components/chat/PreviewTabContextMenu.vue': 1,
    'components/chat/ProjectDropdown.vue': 1,
    // 侧梁工作区树只留行内菜单一个出口，计数随之从 2 降到 1
    'components/chat/SidebarWorkspaceTree.vue': 1,
    'components/chat/TokenUsagePopover.vue': 1,
    // 主面板 + 一级子菜单面板各自挂一次浮层材质
    'components/common/ActionMenu.vue': 2,
    // 同 ActionMenu：主面板 + 二级子菜单面板（ctx 复制子菜单）
    'components/common/ContextMenu.vue': 2,
    'components/common/LxSelect.vue': 2,
    'components/common/LxTooltip.vue': 1,
    // 更新通知卡片（右下角浮层）：发现新版本 / 下载中 / 下载完成三档共用一份浮层材质
    'components/common/UpdateNoticeCard.vue': 1,
    'views/settings/tabs/ModelsTab.vue': 1,
  };
  const actual = {};
  const flatUsers = [];
  for (const {file, source} of files) {
    if (MATERIAL_OWNERS.includes(file)) continue;
    const key = relative(file);
    const count = (source.match(/lx-material-popover(?!-flat)/g) ?? []).length;
    const flatCount = (source.match(/lx-material-popover-flat/g) ?? []).length;
    if (count > 0) actual[key] = count;
    if (flatCount > 0) flatUsers.push(key);
  }
  assert.deepEqual(actual, expected, `浮层出口与预期不符（新增浮层请把文件补进本用例）:\n实际 ${JSON.stringify(actual, null, 2)}`);
  assert.deepEqual(flatUsers, ['components/chat/ChatInputArea.vue'], '只有贴着输入卡片上沿的快捷指令菜单允许无阴影');
});

test('浮层材质单一入口：设计画布内浮层是显式豁免，不得悄悄扩散', () => {  // 设计画布自带一套 `--file-*` 视觉（内嵌小工具菜单），切到应用浮层材质会改画布观感；
  // 这里把它钉成显式豁免：别的地方再出现 `--file-bg` 当浮层底就该重新审视。
  const canvas = fs.readFileSync(path.resolve(__dirname, '../../plugins/design-prototype/src/canvas/DesignCanvasPreview.vue'), 'utf8');
  assert.match(canvas, /\.design-floating-menu\s*\{[^}]*background:\s*var\(--file-bg/, '豁免前提是它确实走画布自己的材质');
  assert.doesNotMatch(canvas, /lx-material-popover/, '豁免的浮层一旦改用统一材质，请删掉这条豁免与对应用例');
});

/**
 * 结构化守卫：菜单 / 下拉 / 提示类浮层（`role=menu|listbox|tooltip`）必须挂材质类。
 *
 * <p>出口清单靠人工维护，总有漏（侧栏工作区菜单、设置页机型下拉就是这么漏掉的）。
 * a11y 语义是浮层的硬特征，正好拿来当探针：新写一个菜单，只要写了 role，这条就一定管得到。</p>
 *
 * <p>两处认可：①类名直接写在元素上；②类名来自同文件的大写常量（如加号菜单的 `PANEL_SHELL`），
 * 此时要求文件里确实出现材质类 —— 常量值写错依然会红。</p>
 */
test('浮层材质单一入口：带 role 的浮层容器必须挂材质类', () => {
  // 设计画布已搬进内置插件（plugins/design-prototype），不在 SRC 范围内；它的小工具菜单走 `--file-*`，
  // 由上面那条按绝对路径读取的用例单独豁免，这里不要再留宿主的陈旧豁免路径。
  const FLOAT_ROLES = new Set(['menu', 'listbox', 'tooltip']);

  const classTextOf = node => {
    const parts = [];
    for (const prop of node.props) {
      if (prop.type === NodeTypes.ATTRIBUTE && prop.name === 'class') parts.push(prop.value?.content ?? '');
      if (prop.name === 'bind' && prop.arg?.content === 'class' && prop.exp) parts.push(prop.exp.content ?? '');
    }
    return parts.join(' ');
  };

  const offenders = [];
  let checked = 0;
  for (const {file, source} of files) {
    if (!file.endsWith('.vue')) continue;
    const key = relative(file);
    const descriptor = parse(source).descriptor;
    if (!descriptor.template) continue;
    const visit = node => {
      if (node.type === NodeTypes.ELEMENT) {
        const roleProp = node.props.find(prop => prop.type === NodeTypes.ATTRIBUTE && prop.name === 'role');
        const role = roleProp?.value?.content ?? '';
        if (FLOAT_ROLES.has(role)) {
          checked += 1;
          const classText = classTextOf(node);
          const usesConstant = /^[A-Z][A-Z0-9_]*$/.test(classText.trim());
          const ok = classText.includes('lx-material-popover')
            || (usesConstant && source.includes('lx-material-popover'));
          if (!ok) offenders.push(`${key} role=${role} class="${classText.trim().slice(0, 60)}"`);
        }
      }
      for (const child of node.children ?? []) visit(child);
      if (node.branches) for (const branch of node.branches) visit(branch);
    };
    visit(baseParse(descriptor.template.content));
  }

  assert.deepEqual(offenders, [], `这些浮层容器没挂 lx-material-popover:\n${offenders.join('\n')}`);
  // 防解析器失效后「一个都没检查」也算绿。
  assert.ok(checked >= 10, `只检查到 ${checked} 个 role 浮层，解析链路可能坏了`);
});
