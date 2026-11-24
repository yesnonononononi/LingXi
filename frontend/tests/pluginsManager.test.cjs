'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const {
  SUPPORTED_HOST_API_VERSION,
  sanitizePluginId,
  sanitizeRelativePath,
  normalizeManifest,
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
  installFromDir,
  refreshFromSource,
  resolveBuiltinPluginsRoot,
  registerPluginsManager,
} = require('../electron/plugins-manager.cjs');

function withTempDir(t, prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function createSamplePluginDir(parentDir, id = 'glass.ui', overrides = {}) {
  const dir = path.join(parentDir, id);
  fs.mkdirSync(path.join(dir, 'assets'), { recursive: true });
  const mainFile = overrides.frontend?.main ?? 'index.js';
  const manifest = {
    schemaVersion: 3,
    id,
    name: '玻璃拟态主题',
    version: '1.2.0',
    frontend: { main: mainFile },
    description: '测试插件',
    author: 'LingXi',
    ...overrides,
  };
  fs.writeFileSync(path.join(dir, 'manifest.json'), JSON.stringify(manifest, null, 2));
  fs.writeFileSync(path.join(dir, mainFile), 'export function apply(ctx) {}');
  fs.writeFileSync(path.join(dir, 'assets', 'bg.png'), Buffer.from([137, 80, 78, 71]));
  return dir;
}

test('sanitizePluginId：合法标识放行，路径穿越、末尾点号与非法字符全拒', () => {
  for (const valid of ['a', 'glass-ui', 'com.lingxi.theme-1', '0abc']) {
    assert.equal(sanitizePluginId(valid), valid);
  }
  for (const invalid of ['', '.', '..', 'a..b', 'a.', '.a', 'A-upper', '../evil', 'a/b', 'a\\b', 'a b', null, 123]) {
    assert.equal(sanitizePluginId(invalid), null, `应拒绝非法 id：${JSON.stringify(invalid)}`);
  }
});

test('sanitizeRelativePath：归一化 ./ 并拒绝越界、盘符、隐藏段', () => {
  assert.equal(sanitizeRelativePath('./assets\\bg.png'), 'assets/bg.png');
  assert.equal(sanitizeRelativePath('index.js'), 'index.js');
  for (const invalid of ['', '/etc/passwd', 'C:\\x.js', '../secret.js', 'a/../b.js', '.hidden/x.js', './']) {
    assert.equal(sanitizeRelativePath(invalid), null, `应拒绝非法路径：${JSON.stringify(invalid)}`);
  }
});

test('normalizeManifest：默认仅接受 v3（默认拒绝 v2 与 v1），显式 allowV2:true 才兼容 v2', () => {
  const okV3 = normalizeManifest({ schemaVersion: 3, id: 'neon.ui', name: 'Neon', version: '1.0.0', frontend: { main: 'index.js' } });
  assert.equal(okV3?.schemaVersion, 3);
  assert.equal(okV3?.id, 'neon.ui');
  assert.equal(okV3?.main, 'index.js');
  assert.equal(okV3?.hostApiVersion, '3');

  assert.throws(
    () => normalizeManifest({ id: 'neon.ui', name: 'Neon', version: '1.0.0' }),
    /旧协议（v2）/,
  );

  const okV2Compat = normalizeManifest({ id: 'neon.ui', name: 'Neon', version: '1.0.0' }, { allowV2: true });
  assert.deepEqual(okV2Compat, {
    id: 'neon.ui',
    name: 'Neon',
    version: '1.0.0',
    main: 'index.js',
    // v2 没有 frontend.styles，统一给 null，消费方不必区分「键缺失」和「空串」
    styles: null,
    hostApiVersion: SUPPORTED_HOST_API_VERSION,
    description: '',
    author: '',
    // v2 协议没有依赖/运行时/能力声明，一律归一化成空值，消费方不必判 undefined
    module: 'single',
    dependencies: {},
    runtime: null,
    engine: {electron: ''},
    permissions: [],
    // v2 没有内置身份概念，恒为 false
    builtin: false,
  });
  assert.equal(normalizeManifest({ id: 'neon.ui', name: 'Neon', version: '1.0.0', hostApiVersion: '1' }, { allowV2: true }), null);
  assert.equal(normalizeManifest({ schemaVersion: 3, id: 'neon.ui', name: '', version: '1.0.0' }), null);
  assert.equal(normalizeManifest({ schemaVersion: 3, id: '../bad', name: 'Bad', version: '1.0.0' }), null);
});

test('installFromDir / listInstalledPlugins / readEntrySource / readAssetDataUrl 完整链路', (t) => {
  const tmp = withTempDir(t, 'lx-plugins-');
  const sourceRoot = path.join(tmp, 'src');
  const pluginsRoot = path.join(tmp, 'installed');
  const sampleDir = createSamplePluginDir(sourceRoot, 'aurora.theme');

  // 创建同级损坏插件，确认不会影响 listInstalledPlugins
  fs.mkdirSync(path.join(pluginsRoot, 'broken.plugin'), { recursive: true });
  fs.writeFileSync(path.join(pluginsRoot, 'broken.plugin', 'manifest.json'), '{bad json');

  const manifest = installFromDir(pluginsRoot, sampleDir);
  assert.equal(manifest.id, 'aurora.theme');
  assert.deepEqual(listInstalledPlugins(pluginsRoot).map(p => p.id), ['aurora.theme']);

  const entry = readEntrySource(pluginsRoot, 'aurora.theme');
  assert.equal(entry.manifest.name, '玻璃拟态主题');
  assert.match(entry.source, /export function apply/);

  const dataUrl = readAssetDataUrl(pluginsRoot, 'aurora.theme', './assets/bg.png');
  assert.match(dataUrl, /^data:image\/png;base64,/);

  assert.throws(() => readAssetDataUrl(pluginsRoot, 'aurora.theme', '../manifest.json'), /非法/);
  assert.throws(() => readAssetDataUrl(pluginsRoot, 'aurora.theme', 'assets/missing.png'), /不存在/);

  // 缺入口文件应在安装前即被拒绝
  const missingEntryDir = path.join(sourceRoot, 'no-entry');
  fs.mkdirSync(missingEntryDir, { recursive: true });
  fs.writeFileSync(path.join(missingEntryDir, 'manifest.json'), JSON.stringify({ schemaVersion: 3, id: 'no-entry', name: 'NoEntry', version: '1.0.0', frontend: { main: 'index.js' } }));
  assert.throws(() => installFromDir(pluginsRoot, missingEntryDir), /入口文件不存在/);
});

test('refreshFromSource：按来源记录重刷快照，源目录丢失/id 串包/无来源一律拒绝', (t) => {
  const tmp = withTempDir(t, 'lx-plugins-refresh-');
  const sourceRoot = path.join(tmp, 'src');
  const pluginsRoot = path.join(tmp, 'installed');
  const sampleDir = createSamplePluginDir(sourceRoot, 'aurora.theme');

  installFromDir(pluginsRoot, sampleDir);

  // 来源记录落在快照目录内（卸载删目录即一并清掉），并随 list 一起回到界面
  const installedDir = path.join(pluginsRoot, 'aurora.theme');
  const metaRaw = JSON.parse(fs.readFileSync(path.join(installedDir, '.source.json'), 'utf8'));
  assert.equal(path.resolve(metaRaw.sourceDir), path.resolve(sampleDir));
  assert.deepEqual(listInstalledPlugins(pluginsRoot).map(p => p.sourceDir), [path.resolve(sampleDir)]);

  // 改源目录 → 刷新后快照拿到新内容与新版本
  fs.writeFileSync(path.join(sampleDir, 'index.js'), 'export function apply(ctx) { /* v2 */ }');
  fs.writeFileSync(path.join(sampleDir, 'manifest.json'), JSON.stringify({ schemaVersion: 3, id: 'aurora.theme', name: '玻璃拟态主题', version: '2.0.0', frontend: { main: 'index.js' } }));
  const refreshed = refreshFromSource(pluginsRoot, 'aurora.theme');
  assert.equal(refreshed.version, '2.0.0');
  assert.match(readEntrySource(pluginsRoot, 'aurora.theme').source, /v2/);
  assert.equal(readEntrySource(pluginsRoot, 'aurora.theme').manifest.version, '2.0.0');

  // 刷新后来源记录仍然在（整目录替换会把旧的 meta 一起换掉，必须在落盘后重写）
  assert.equal(fs.existsSync(path.join(installedDir, '.source.json')), true);

  // 源目录被删：报明确路径，且旧快照仍然可用（不能刷新失败就把插件搞没）
  fs.rmSync(sampleDir, { recursive: true, force: true });
  assert.throws(() => refreshFromSource(pluginsRoot, 'aurora.theme'), /源目录已不存在/);
  assert.equal(readEntrySource(pluginsRoot, 'aurora.theme').manifest.version, '2.0.0');

  // 源目录被改指到另一个插件：拒绝，避免把别的插件塞进这个身份
  const otherDir = createSamplePluginDir(sourceRoot, 'other.plugin');
  fs.writeFileSync(path.join(installedDir, '.source.json'), JSON.stringify({ sourceDir: otherDir }));
  assert.throws(() => refreshFromSource(pluginsRoot, 'aurora.theme'), /不一致/);

  // 没有来源记录（内置/旧版安装）：明确拒绝，不静默降级成「重新扫描清单」
  fs.rmSync(path.join(installedDir, '.source.json'), { force: true });
  assert.throws(() => refreshFromSource(pluginsRoot, 'aurora.theme'), /没有记录安装来源/);

  // 未安装的 id 与非法 id
  assert.throws(() => refreshFromSource(pluginsRoot, 'nope.plugin'), /未安装/);
  assert.throws(() => refreshFromSource(pluginsRoot, '../evil'), /ID 非法/);
});

test('installFromDir：换入失败时旧快照原样可用，最坏只多一个 .trash 垃圾目录', (t) => {
  const tmp = withTempDir(t, 'lx-plugins-atomic-');
  const sourceRoot = path.join(tmp, 'src');
  const pluginsRoot = path.join(tmp, 'installed');
  const sampleDir = createSamplePluginDir(sourceRoot, 'atomic.theme');
  installFromDir(pluginsRoot, sampleDir);

  // 源目录升级到 v2，随后两次失败都发生在 Windows 上真实存在的窗口期
  fs.writeFileSync(path.join(sampleDir, 'index.js'), 'export function apply(ctx) { /* v2 */ }');
  const realRename = fs.renameSync;
  t.after(() => { fs.renameSync = realRename; });

  // ① 旧目录挪不走（被占用）：新快照压根不落盘，旧快照必须仍有 v1
  fs.renameSync = (from, to) => {
    if (path.basename(from) === 'atomic.theme') throw Object.assign(new Error('EPERM: operation not permitted'), { code: 'EPERM' });
    return realRename(from, to);
  };
  assert.throws(() => installFromDir(pluginsRoot, sampleDir), /EPERM/);
  assert.match(readEntrySource(pluginsRoot, 'atomic.theme').source, /apply\(ctx\) \{\}/);
  assert.equal(readEntrySource(pluginsRoot, 'atomic.theme').manifest.version, '1.2.0');

  // ② 旧目录已让位、新目录换入失败：必须把旧目录改回原名，而不是让插件凭空消失
  fs.renameSync = (from, to) => {
    if (path.basename(from).startsWith('.tmp-')) throw Object.assign(new Error('EPERM: operation not permitted'), { code: 'EPERM' });
    return realRename(from, to);
  };
  assert.throws(() => installFromDir(pluginsRoot, sampleDir), /EPERM/);
  fs.renameSync = realRename;

  const entry = readEntrySource(pluginsRoot, 'atomic.theme');
  assert.equal(entry.manifest.version, '1.2.0');
  assert.doesNotMatch(entry.source, /v2/);
  assert.equal(readAssetDataUrl(pluginsRoot, 'atomic.theme', 'assets/bg.png').startsWith('data:image/png;base64,'), true);
  // 失败路径不留 .tmp / .trash 残骸，插件清单里也不会多出垃圾条目
  assert.deepEqual(fs.readdirSync(pluginsRoot).filter(name => name.startsWith('.')), []);
  assert.deepEqual(listInstalledPlugins(pluginsRoot).map(p => p.id), ['atomic.theme']);
});

function createStubIpc(trusted, userDataDir, pickedDir) {
  const handlers = new Map();
  const removed = [];
  const api = registerPluginsManager({
    ipcMain: {
      handle: (ch, fn) => handlers.set(ch, fn),
      removeHandler: (ch) => { removed.push(ch); handlers.delete(ch); },
    },
    dialog: {
      showOpenDialog: async () => pickedDir ? { canceled: false, filePaths: [pickedDir] } : { canceled: true, filePaths: [] },
    },
    shell: {
      openPath: async () => '',
    },
    getWindow: () => null,
    userDataDir,
    assertTrustedSender: () => trusted,
  });
  return { handlers, removed, api };
}

function createStubIpcWithBuiltin(trusted, userDataDir, pickedDir, builtinPluginsRoot) {
  const handlers = new Map();
  registerPluginsManager({
    ipcMain: {
      handle: (ch, fn) => handlers.set(ch, fn),
      removeHandler: (ch) => handlers.delete(ch),
    },
    dialog: {
      showOpenDialog: async () => pickedDir ? { canceled: false, filePaths: [pickedDir] } : { canceled: true, filePaths: [] },
    },
    shell: { openPath: async () => '' },
    getWindow: () => null,
    userDataDir,
    builtinPluginsRoot,
    assertTrustedSender: () => trusted,
  });
  return { handlers };
}

test('IPC 注册、未授权来源全拒与 close 注销', async (t) => {
  const tmp = withTempDir(t, 'lx-plugins-ipc-');
  const untrusted = createStubIpc(false, tmp);

  const expectedChannels = [
    'plugins:list',
    'plugins:inspect',
    'plugins:read-entry',
    'plugins:read-asset',
    'plugins:install-from-dir',
    'plugins:pick-zip',
    'plugins:install-from-zip',
    'plugins:refresh',
    'plugins:uninstall',
    'plugins:open-dir',
  ];
  assert.deepEqual([...untrusted.handlers.keys()].sort(), [...expectedChannels].sort());

  for (const ch of expectedChannels) {
    const res = await untrusted.handlers.get(ch)({}, { id: 'a', path: 'x' });
    assert.equal(res.ok, false, `${ch} 必须拒绝未授权来源`);
    assert.match(res.error, /未授权/);
  }
  untrusted.api.close();
  assert.equal(untrusted.handlers.size, 0);
  assert.doesNotThrow(() => untrusted.api.close());

  const srcDir = createSamplePluginDir(path.join(tmp, 'picked'), 'sample.skin');
  const trusted = createStubIpc(true, tmp, srcDir);
  const installRes = await trusted.handlers.get('plugins:install-from-dir')({});
  assert.equal(installRes.ok, true);
  assert.equal(installRes.manifest.id, 'sample.skin');

  const listRes = await trusted.handlers.get('plugins:list')({});
  assert.deepEqual(listRes.plugins.map(p => p.id), ['sample.skin']);

  const uninstallRes = await trusted.handlers.get('plugins:uninstall')({}, 'sample.skin');
  assert.equal(uninstallRes.ok, true);
  assert.deepEqual((await trusted.handlers.get('plugins:list')({})).plugins, []);
});

test('模块不依赖 electron，可在普通 Node 下单测', () => {
  const src = fs.readFileSync(path.join(__dirname, '../electron/plugins-manager.cjs'), 'utf8');
  assert.doesNotMatch(src, /require\(\s*['"]electron['"]\s*\)/);
});

test('resolveBuiltinPluginsRoot：只解析不读盘，开发态指向仓库 plugins/', (t) => {
  // 开发态：仓库 plugins/ 就是内置根（命令 npm run app:dev 开箱即见内置插件）
  const devRoot = resolveBuiltinPluginsRoot();
  assert.equal(devRoot, path.resolve(__dirname, '../../plugins'), '开发态内置根必须是仓库 plugins/');
  assert.equal(
    resolveBuiltinPluginsRoot({isPackaged: false, resourcesPath: 'C:\\app\\resources'}),
    devRoot,
    '开发态不看 resourcesPath',
  );

  // 打包态才用 resourcesPath，且不去碰磁盘：目录根本不存在也照样返回拼接结果
  const resources = path.join(withTempDir(t, 'lx-builtin-root-'), 'resources');
  assert.equal(resolveBuiltinPluginsRoot({isPackaged: true, resourcesPath: resources}), path.join(resources, 'plugins'));
  assert.equal(fs.existsSync(path.join(resources, 'plugins')), false, '解析路径不得顺手建目录');

  // resourcesPath 缺失/非字符串一律 null，不给「相对当前工作目录」这种隐式兜底
  assert.equal(resolveBuiltinPluginsRoot({isPackaged: true}), null);
  assert.equal(resolveBuiltinPluginsRoot({isPackaged: true, resourcesPath: '   '}), null);
  assert.equal(resolveBuiltinPluginsRoot({isPackaged: true, resourcesPath: 42}), null);
});

test('内置插件：随包根目录合并进清单、优先于同 id 安装副本、不可卸载/刷新/被同名顶替', async (t) => {
  const tmp = withTempDir(t, 'lx-builtin-life-');
  const builtinRoot = path.join(tmp, 'resources', 'plugins');
  const pluginsRoot = path.join(tmp, 'plugins');
  createSamplePluginDir(builtinRoot, 'design.protocol', {builtin: true});
  // 预置根里没声明 builtin 的目录只是本地实验插件：不进「内置插件」，也不许卸载
  createSamplePluginDir(builtinRoot, 'lab.experiment', {version: '0.1.0'});
  fs.mkdirSync(pluginsRoot, { recursive: true });
  // 用户装了一个同 id 的副本：清单里只能出现内置那一份，否则前端会拿到两个身份
  createSamplePluginDir(pluginsRoot, 'design.protocol', {version: '0.0.1'});
  createSamplePluginDir(pluginsRoot, 'user.skin', {version: '9.9.9'});

  const stub = createStubIpcWithBuiltin(true, tmp, null, builtinRoot);

  const list = await stub.handlers.get('plugins:list')({});
  assert.deepEqual(list.plugins.map(p => p.id).sort(), ['design.protocol', 'lab.experiment', 'user.skin']);
  const builtin = list.plugins.find(p => p.id === 'design.protocol');
  assert.equal(builtin.builtin, true, '声明了 builtin 的插件必须标 builtin，前端据此分内置 Tab 并给受信能力');
  assert.equal(builtin.removable, false);
  assert.equal(builtin.version, '1.2.0', '同 id 时必须用内置那一份，不能让安装副本顶掉受信身份');
  const lab = list.plugins.find(p => p.id === 'lab.experiment');
  assert.equal(lab.builtin, false, '没声明 builtin 的预置目录只是本地实验插件');
  assert.equal(lab.removable, false, '但它不在用户插件目录里，同样不能卸载');
  assert.equal(list.plugins.find(p => p.id === 'user.skin').builtin, false);
  assert.equal(list.plugins.find(p => p.id === 'user.skin').removable, true);

  const entry = await stub.handlers.get('plugins:read-entry')({}, 'design.protocol');
  assert.equal(entry.ok, true);
  assert.match(entry.source, /apply/);

  assert.match((await stub.handlers.get('plugins:uninstall')({}, 'design.protocol')).error, /预置插件不能卸载/);
  assert.match((await stub.handlers.get('plugins:refresh')({}, 'design.protocol')).error, /预置插件/);
  // 本地实验插件同样不允许卸载：它不在用户插件目录里，删不动
  assert.match((await stub.handlers.get('plugins:uninstall')({}, 'lab.experiment')).error, /预置插件不能卸载/);
});

test('内置插件：安装同名插件被拒（否则用户可改的代码会继承受信身份）', async (t) => {
  const tmp = withTempDir(t, 'lx-builtin-id-');
  const builtinRoot = path.join(tmp, 'resources', 'plugins');
  createSamplePluginDir(builtinRoot, 'design.protocol', {builtin: true});
  const pickedDir = createSamplePluginDir(path.join(tmp, 'picked'), 'design.protocol');

  const stub = createStubIpcWithBuiltin(true, tmp, pickedDir, builtinRoot);
  const res = await stub.handlers.get('plugins:install-from-dir')({});
  assert.equal(res.ok, false);
  assert.match(res.error, /被随应用预置的插件占用/);
});

test('resolveBuiltinPluginsRoot：环境变量可覆盖内置根（打包态/开发态都优先）', (t) => {
  const root = path.join(withTempDir(t, 'lx-builtin-env-'), 'plugins');
  assert.equal(
    resolveBuiltinPluginsRoot({isPackaged: false, env: {LINGXI_BUILTIN_PLUGINS_ROOT: root}}),
    path.resolve(root),
    '本机试跑别的内置根要能覆盖开发态默认值',
  );
  assert.equal(
    resolveBuiltinPluginsRoot({isPackaged: false, env: {}}),
    path.resolve(__dirname, '../../plugins'),
    '不设环境变量时开发态默认读仓库 plugins/',
  );
});

test('manifest v3：支持纯声明式插件、拒绝非空 backend、可通过 allowV2:false 拒绝旧协议', (t) => {
  const v3Decl = normalizeManifest({
    schemaVersion: 3,
    id: 'acme.ocean',
    name: '海洋主题',
    version: '1.0.0',
    backend: null,
    contributes: { themes: [{ id: 'ocean', label: '海洋' }] },
  });
  assert.equal(v3Decl?.schemaVersion, 3);
  assert.equal(v3Decl?.main, null);
  assert.equal(v3Decl?.legacyV2, false);

  assert.throws(
    () => normalizeManifest({
      schemaVersion: 3,
      id: 'acme.backend',
      name: '带后端',
      version: '1.0.0',
      backend: { main: 'server.jar' },
    }),
    /本版本暂不支持后端插件/,
  );

  assert.throws(
    () => normalizeManifest({
      id: 'legacy.skin',
      name: '旧主题',
      version: '1.0.0',
      main: 'index.js',
      hostApiVersion: '2',
    }),
    /旧协议（v2）/,
  );

  // 纯声明式 v3 目录安装（无 frontend.main）应成功且 readEntrySource 返回空源码
  const tmp = withTempDir(t, 'lx-v3-');
  const srcDir = path.join(tmp, 'src', 'acme.ocean');
  const rootDir = path.join(tmp, 'installed');
  fs.mkdirSync(srcDir, { recursive: true });
  fs.writeFileSync(path.join(srcDir, 'manifest.json'), JSON.stringify({
    schemaVersion: 3,
    id: 'acme.ocean',
    name: '海洋主题',
    version: '1.0.0',
    backend: null,
    contributes: { themes: [] },
  }));
  const installed = installFromDir(rootDir, srcDir);
  assert.equal(installed.schemaVersion, 3);
  assert.equal(readEntrySource(rootDir, 'acme.ocean').source, '');
});
