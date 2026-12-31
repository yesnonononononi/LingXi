/**
 * 发布链路守卫：内置插件必须**在 CI 里从源码重建**，否则安装包缺插件或带旧插件。
 *
 * <p>背景：`plugins-dist/` 是 .gitignore 目录，干净 runner 上不存在，而 Tauri 的
 * `bundle.resources` 正是从 `../../plugins-dist/builtin/*.zip` 取包。release.yml
 * 走的是裸 `npm run tauri:build`（不是 `npm run app:build`），所以漏掉 plugins:pack
 * 会打出一个「一个内置插件都没有」的包，而所有闸门照样全绿 —— 本地成功推不出 runner 成功。</p>
 */
const {test, describe} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const REPO_ROOT = path.resolve(FRONTEND_ROOT, '..');
const packageConfig = require('../package.json');
const tauriConfig = JSON.parse(
  fs.readFileSync(path.join(FRONTEND_ROOT, 'src-tauri', 'tauri.conf.json'), 'utf8'),
);

describe('发布链路：内置插件', () => {
  test('plugins:pack 先从源码重建再打包（不许直接打包旧 dist）', () => {
    const script = packageConfig.scripts['plugins:pack'];
    assert.ok(script, '缺少 plugins:pack 脚本');
    assert.match(script, /plugins:build:check/, 'plugins:pack 必须先跑 plugins:build:check');
    assert.match(script, /pack-plugins\.mjs/, 'plugins:pack 最终要调 pack-plugins.mjs');
  });

  test('每个 app:build* 都经过 plugins:pack', () => {
    const entries = Object.entries(packageConfig.scripts).filter(([name]) => name.startsWith('app:build'));
    assert.ok(entries.length > 0, '没有 app:build* 脚本？');
    for (const [name, script] of entries) {
      assert.match(script, /plugins:pack/, `${name} 没有打包内置插件`);
    }
  });

  test('release.yml 在 tauri:build 之前构建内置插件并核对 zip', () => {
    const workflow = fs.readFileSync(path.join(REPO_ROOT, '.github/workflows/release.yml'), 'utf8');
    const packAt = workflow.indexOf('npm run plugins:pack');
    const builderAt = workflow.indexOf('npm run tauri:build');
    assert.ok(packAt > 0, 'release.yml 没有 plugins:pack 步骤：runner 上 plugins-dist 不存在');
    assert.ok(builderAt > 0, 'release.yml 没找到 npm run tauri:build 步骤');
    assert.ok(packAt < builderAt, 'plugins:pack 必须在 tauri:build 之前');
    const checkAt = workflow.indexOf('scripts/check-builtin-plugins.mjs');
    assert.ok(checkAt > packAt && checkAt < builderAt, 'release.yml 必须在打包后、tauri:build 前跑内置插件清单门禁');
  });

  test('仓库里 builtin: true 的清单集合恰等于内置清单（手滑标内置会红）', async () => {
    const {BUILTIN_PLUGIN_IDS} = await import('../scripts/check-builtin-plugins.mjs');
    const pluginsRoot = path.join(REPO_ROOT, 'plugins');
    const builtinIds = fs
      .readdirSync(pluginsRoot, {withFileTypes: true})
      .filter((entry) => entry.isDirectory())
      .map((entry) => path.join(pluginsRoot, entry.name, 'manifest.json'))
      .filter((manifest) => fs.existsSync(manifest))
      .filter((manifest) => JSON.parse(fs.readFileSync(manifest, 'utf8')).builtin === true)
      .map((manifest) => JSON.parse(fs.readFileSync(manifest, 'utf8')).id)
      .sort();
    assert.deepEqual(builtinIds, [...BUILTIN_PLUGIN_IDS].sort());
  });

  test('内置插件清单门禁：缺 zip / 混入测试素材 zip 都拦下', async () => {
    const {BUILTIN_PLUGIN_IDS, checkBuiltinZips} = await import('../scripts/check-builtin-plugins.mjs');
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-builtin-zips-'));
    try {
      for (const id of BUILTIN_PLUGIN_IDS) fs.writeFileSync(path.join(dir, `${id}.zip`), '');
      assert.deepEqual(checkBuiltinZips(dir), []);

      fs.writeFileSync(path.join(dir, 'liquid-glass-theme.zip'), '');
      assert.match(checkBuiltinZips(dir).join('\n'), /混入非内置插件 zip：liquid-glass-theme/);

      fs.rmSync(path.join(dir, 'lingxi-terminal.zip'));
      assert.match(checkBuiltinZips(dir).join('\n'), /缺少内置插件 zip：lingxi-terminal/);
    } finally {
      fs.rmSync(dir, {recursive: true, force: true});
    }
  });

  test('内置插件清单门禁：空目录（干净 runner 未打包）会被拦下', async () => {
    const {checkBuiltinZips} = await import('../scripts/check-builtin-plugins.mjs');
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-builtin-empty-'));
    try {
      assert.match(checkBuiltinZips(dir).join('\n'), /里没有 zip，安装包会缺内置插件/);
    } finally {
      fs.rmSync(dir, {recursive: true, force: true});
    }
  });

  test('tauri.conf.json bundle.resources 从 ../../plugins-dist/builtin/*.zip 取内置包（不带 market 包）', () => {
    const resources = tauriConfig?.bundle?.resources ?? {};
    assert.equal(
      resources['../../plugins-dist/builtin/*.zip'],
      'resources/plugins/',
      'bundle.resources 必须将 ../../plugins-dist/builtin/*.zip 映射到 resources/plugins/',
    );
  });
});
