const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

const {
  PACK_CATEGORIES,
  LEGACY_PACK_CATEGORIES,
  ALLOWED_CATEGORIES,
  INTERACTION_CARD_TABS,
  TASK_PROGRESS_TABS,
  CHAT_MESSAGE_TABS,
  scanCustomPacksDir,
} = require('../electron/packs-manager.cjs');

/**
 * 扩展包类目契约用例。
 *
 * <p><b>守护的缺陷：</b>UI、类型定义与开放文档都按 8 个类目出货，主进程白名单却只放行 6 个，
 * `motion` / `taskProgress` / `interactionCard` 三类本地包会被 `normalizeRemoteManifest` 静默丢弃
 * （返回 null），用户按文档写完只看到「未发现合法扩展包」；同一常量还让在线注册表直接报
 * 「非法扩展包类目」。</p>
 *
 * <p><b>为什么期望值写成字面量：</b>最初这组用例直接遍历 `PACK_CATEGORIES` 造包，
 * 于是把常量里的 `taskProgress` 删掉时，期望值跟着一起缩水，测试照样绿——安慰剂。
 * 现在期望值钉成字面量，只改常量不改契约就会变红。</p>
 */
const EXPECTED_CATEGORIES = [
  'theme',
  'font',
  'background',
  'sidebar',
  'input',
  'motion',
  'taskProgress',
  'interactionCard',
  'chatMessage',
];

/** 在 root 下按 category 造一个最小合法扩展包，返回目录名。 */
function writeProbePack(root, category) {
  const id = `probe-${category.toLowerCase()}`;
  const dir = path.join(root, id);
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(
    path.join(dir, 'manifest.json'),
    JSON.stringify(
      {
        id,
        category,
        name: `探针 ${category}`,
        version: '1.0.0',
        hostApiVersion: '1',
        entryCss: 'pack.css',
      },
      null,
      2,
    ),
    'utf8',
  );
  fs.writeFileSync(path.join(dir, 'pack.css'), ':root { --lx-probe: 1; }\n', 'utf8');
  return id;
}

test('主进程类目白名单与契约一致', () => {
  assert.deepEqual(
    [...PACK_CATEGORIES].sort(),
    [...EXPECTED_CATEGORIES].sort(),
    '主进程类目白名单与契约不一致：少一个类目就会静默丢弃该类目的本地包',
  );
});

test('渲染进程 OfficialPackCategory 与主进程白名单保持一致', () => {
  const typesPath = path.resolve(__dirname, '..', 'src', 'packs', 'types.ts');
  const source = fs.readFileSync(typesPath, 'utf8');
  const match = source.match(/export type OfficialPackCategory\s*=([^;]+);/);
  assert.ok(match, '未能从 src/packs/types.ts 解析出 OfficialPackCategory 联合类型');

  const rendererCategories = [...match[1].matchAll(/'([a-zA-Z]+)'/g)].map(m => m[1]);
  assert.deepEqual(
    [...rendererCategories].sort(),
    [...EXPECTED_CATEGORIES].sort(),
    'types.ts 的类目联合类型与契约不一致：渲染进程会归类出错，设置页卡片与 manifest 对不上',
  );
  assert.deepEqual(
    [...PACK_CATEGORIES].sort(),
    [...rendererCategories].sort(),
    '主进程白名单与渲染进程类型分裂了（历史上就是这里出的问题）',
  );
});

test('scanCustomPacksDir 接受全部官方类目的本地扩展包', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-pack-categories-'));
  try {
    for (const category of EXPECTED_CATEGORIES) {
      writeProbePack(tmpRoot, category);
    }

    const res = scanCustomPacksDir(tmpRoot);
    assert.equal(res.ok, true, res.error);

    const accepted = res.packs.map(p => p.category).sort();
    assert.deepEqual(
      accepted,
      [...EXPECTED_CATEGORIES].sort(),
      `本地包类目丢包：期望 ${[...EXPECTED_CATEGORIES].sort().join(',')}，实际 ${accepted.join(',')}`,
    );
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test('scanCustomPacksDir 丢弃未知类目，但不影响同目录下的合法包', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-pack-categories-bad-'));
  try {
    writeProbePack(tmpRoot, 'sidebar');
    const badId = writeProbePack(tmpRoot, 'notACategory');

    const res = scanCustomPacksDir(tmpRoot);
    assert.equal(res.ok, true, res.error);
    assert.equal(res.packs.length, 1, '未知类目必须被丢弃，且不能牵连其它包');
    assert.equal(res.packs[0].category, 'sidebar');
    assert.ok(!res.packs.some(p => p.id === badId), `未知类目 ${badId} 不应被接受`);
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test('历史别名 component 仍被接受，但不属于官方类目', () => {
  assert.equal(PACK_CATEGORIES.includes('component'), false, 'component 不应出现在官方类目里');
  assert.equal(LEGACY_PACK_CATEGORIES.includes('component'), true);
  assert.equal(ALLOWED_CATEGORIES.has('component'), true, '历史别名一旦拒绝，早期包会集体失效');

  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-pack-categories-legacy-'));
  try {
    writeProbePack(tmpRoot, 'component');
    const res = scanCustomPacksDir(tmpRoot);
    assert.equal(res.ok, true, res.error);
    assert.equal(res.packs.length, 1);
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

/** 按类目 + 子 Tab 归类造一个本地包，返回目录名。 */
function writeSubTabPack(root, category, tabField, tabValue) {
  const id = `probe-sub-${category.toLowerCase()}-${String(tabField).toLowerCase()}`;
  const dir = path.join(root, id);
  fs.mkdirSync(dir, { recursive: true });
  const manifest = {
    id,
    category,
    name: `探针 ${category} ${tabValue}`,
    version: '1.0.0',
    hostApiVersion: '1',
    entryCss: 'pack.css',
  };
  if (tabField) manifest[tabField] = tabValue;
  fs.writeFileSync(path.join(dir, 'manifest.json'), JSON.stringify(manifest, null, 2), 'utf8');
  fs.writeFileSync(path.join(dir, 'pack.css'), ':root { --lx-probe: 1; }\n', 'utf8');
  return id;
}

/**
 * 子 Tab 归类契约：外部包声明「挂在哪个子 Tab 下」的那三个字段，必须从 manifest 一路透传到渲染层。
 *
 * <p><b>守护的缺陷：</b>开放文档把这几个字段写成必填、并宣称「支持按子 Tab 独立叠加」，
 * 而主进程 `normalizeRemoteManifest` 当时只搬运 11 个字段，三个子 Tab 字段被静默丢弃；
 * 渲染层 `toPackMeta` 又漏一遍。结果是同类目第二个包覆盖第一个（因为都落到同一个默认 Tab），
 * 用户按文档写完了却什么都没有报错。</p>
 *
 * <p><b>为什么期望值写字面量：</b>与类目用例同因 —— 直接遍历常量造期望值，删掉常量里的值时
 * 期望值跟着缩水，测试照样绿。</p>
 */
const EXPECTED_INTERACTION_TABS = ['approval', 'plan', 'choice'];
const EXPECTED_TASK_PROGRESS_TABS = ['background', 'checklist', 'pendingQueue'];
const EXPECTED_CHAT_MESSAGE_TABS = ['userMessage', 'messageItem', 'processThought', 'processTool', 'processSubAgent'];

test('子 Tab 归类白名单与渲染进程类型一致', () => {
  const typesPath = path.resolve(__dirname, '..', 'src', 'packs', 'types.ts');
  const source = fs.readFileSync(typesPath, 'utf8');

  const pairs = [
    ['InteractionCardTab', INTERACTION_CARD_TABS, EXPECTED_INTERACTION_TABS],
    ['TaskProgressTab', TASK_PROGRESS_TABS, EXPECTED_TASK_PROGRESS_TABS],
    ['ChatMessageTab', CHAT_MESSAGE_TABS, EXPECTED_CHAT_MESSAGE_TABS],
  ];

  assert.deepEqual([...INTERACTION_CARD_TABS].sort(), [...EXPECTED_INTERACTION_TABS].sort());
  assert.deepEqual([...TASK_PROGRESS_TABS].sort(), [...EXPECTED_TASK_PROGRESS_TABS].sort());
  assert.deepEqual([...CHAT_MESSAGE_TABS].sort(), [...EXPECTED_CHAT_MESSAGE_TABS].sort());

  for (const [typeName, actual, expected] of pairs) {
    const match = source.match(new RegExp(`export type ${typeName}\\s*=([^;]+);`));
    assert.ok(match, `未能从 src/packs/types.ts 解析出 ${typeName} 联合类型`);
    const declared = [...match[1].matchAll(/'([a-zA-Z]+)'/g)].map(m => m[1]);
    assert.deepEqual(
      [...declared].sort(),
      [...expected].sort(),
      `${typeName} 与主进程白名单不一致：不一致的那一项会让该类包落到默认子 Tab，且不报错`,
    );
    assert.deepEqual([...declared].sort(), [...actual].sort(), `${typeName} 与主进程常量分裂了`);
  }
});

test('scanCustomPacksDir 原样透传三个子 Tab 归类字段', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-pack-subtab-'));
  try {
    writeSubTabPack(tmpRoot, 'interactionCard', 'interactionTab', 'plan');
    writeSubTabPack(tmpRoot, 'taskProgress', 'taskProgressTab', 'checklist');
    writeSubTabPack(tmpRoot, 'chatMessage', 'chatMessageTab', 'processTool');

    const res = scanCustomPacksDir(tmpRoot);
    assert.equal(res.ok, true, res.error);
    assert.equal(res.packs.length, 3, '三个类目的包都应被接受');

    const byCategory = Object.fromEntries(res.packs.map(pack => [pack.category, pack]));
    assert.equal(
      byCategory.interactionCard.interactionTab,
      'plan',
      'interactionTab 未透传：该包会落到 approval 子 Tab，用户按文档声明的归类失效',
    );
    assert.equal(byCategory.taskProgress.taskProgressTab, 'checklist', 'taskProgressTab 未透传');
    assert.equal(byCategory.chatMessage.chatMessageTab, 'processTool', 'chatMessageTab 未透传');
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test('非法子 Tab 归类值被丢弃，但不会让整包失效', () => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-pack-subtab-bad-'));
  try {
    // 文档明确提醒过 taskprogress / interaction-card 这类写法会被拒；拒的是字段值，不是整包。
    writeSubTabPack(tmpRoot, 'chatMessage', 'chatMessageTab', 'process-tool');
    writeSubTabPack(tmpRoot, 'taskProgress', 'taskProgressTab', 'checklist');

    const res = scanCustomPacksDir(tmpRoot);
    assert.equal(res.ok, true, res.error);
    assert.equal(res.packs.length, 2, '拼错子 Tab 不该连包一起丢：样式仍然全局生效，落默认 Tab 可用');

    const chatPack = res.packs.find(pack => pack.category === 'chatMessage');
    assert.equal(chatPack.chatMessageTab, undefined, '非法归值得丢成 undefined，交给渲染层落默认 Tab');
    const taskPack = res.packs.find(pack => pack.category === 'taskProgress');
    assert.equal(taskPack.taskProgressTab, 'checklist', '同目录下的合法包不受牵连');
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});
