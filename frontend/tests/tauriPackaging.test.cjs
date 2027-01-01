'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { pathToFileURL } = require('node:url');

const frontendRoot = path.resolve(__dirname, '..');
const packageConfig = require('../package.json');

test('Windows 产品 ICO 各条目尺寸与 PNG 一致，覆盖任务栏和安装包尺寸', () => {
  const icon = fs.readFileSync(path.join(frontendRoot, 'src-tauri/icons/icon.ico'));
  assert.equal(icon.readUInt16LE(0), 0);
  assert.equal(icon.readUInt16LE(2), 1);
  const count = icon.readUInt16LE(4);
  const sizes = [];
  for (let index = 0; index < count; index++) {
    const entry = 6 + index * 16;
    const width = icon[entry] || 256;
    const height = icon[entry + 1] || 256;
    const length = icon.readUInt32LE(entry + 8);
    const offset = icon.readUInt32LE(entry + 12);
    const png = icon.subarray(offset, offset + length);
    assert.equal(png.length, length);
    assert.equal(png.subarray(1, 4).toString(), 'PNG');
    assert.equal(png.readUInt32BE(16), width);
    assert.equal(png.readUInt32BE(20), height);
    sizes.push(width);
  }
  assert.deepEqual(sizes, [16, 24, 32, 48, 64, 128, 256]);
  assert.deepEqual(
    fs.readFileSync(path.join(frontendRoot, 'src-tauri/icons/icon.png')),
    fs.readFileSync(path.join(frontendRoot, 'src/assets/lingxi-agent-logo.png'))
  );
});

test('Tauri 打包配置（tauri.conf.json / Cargo.toml / NSIS hooks）与版本号一致', () => {
  const tauriConf = JSON.parse(
    fs.readFileSync(path.join(frontendRoot, 'src-tauri/tauri.conf.json'), 'utf8')
  );
  const cargoToml = fs.readFileSync(path.join(frontendRoot, 'src-tauri/Cargo.toml'), 'utf8');
  const cargoVersionMatch = cargoToml.match(/^version\s*=\s*"([^"]+)"/m);

  assert.equal(tauriConf.version, packageConfig.version);
  assert.ok(cargoVersionMatch, 'Cargo.toml 缺少 version 字段');
  assert.equal(cargoVersionMatch[1], packageConfig.version);
  assert.equal(tauriConf.identifier, 'com.lingxi.lx');
  assert.equal(tauriConf.productName, 'LX');
  assert.ok(Array.isArray(tauriConf.bundle.icon) && tauriConf.bundle.icon.includes('icons/icon.ico'));
  assert.equal(
    tauriConf.bundle.resources['../../packages/lx-cli/dist/index.js'],
    'resources/lx-cli/index.js',
    '安装包必须携带 lx CLI 产物'
  );
  assert.equal(
    tauriConf.bundle.resources['scripts/lx.cmd'],
    'resources/scripts/lx.cmd',
    '安装包必须携带 lx CLI 启动器'
  );
  assert.equal(
    tauriConf.bundle.resources['../build/node'],
    undefined,
    'Node 运行时改为按需下载，安装包不得再随包分发'
  );
  // 后端产物按平台分家（build/backend/<platform>），只有 Windows 打包配置知道自己要哪一份
  assert.equal(
    tauriConf.bundle.resources['../build/backend'],
    undefined,
    '基础配置不得直接拷整个 build/backend：那里按平台分目录'
  );
  const windowsConf = JSON.parse(
    fs.readFileSync(path.join(frontendRoot, 'src-tauri/tauri.windows.conf.json'), 'utf8')
  );
  assert.equal(
    windowsConf.bundle.resources['../build/backend/win-x64'],
    'resources/backend',
    'Windows 打包必须携带 win-x64 后端产物，且落到宿主要找的 resources/backend'
  );
  assert.equal(
    tauriConf.bundle.resources['scripts/lx-path.ps1'],
    'resources/scripts/lx-path.ps1',
    '安装包必须携带 PATH 登记脚本'
  );
  assert.equal(tauriConf.bundle.windows.nsis.installerHooks, 'nsis/hooks.nsh');

  const hooks = fs.readFileSync(path.join(frontendRoot, 'src-tauri/nsis/hooks.nsh'), 'utf8');
  assert.match(hooks, /NSIS_HOOK_PREINSTALL/);
  assert.match(hooks, /NSIS_HOOK_POSTINSTALL/);
  assert.match(hooks, /NSIS_HOOK_PREUNINSTALL/);
  assert.match(hooks, /resources\\scripts\\lx\.cmd/, 'POSTINSTALL 必须从打包资源拷出 lx.cmd');
  assert.doesNotMatch(hooks, /resources\\node\\node\.exe/, '启动器不得再引用随包 node');
  assert.doesNotMatch(hooks, /\b0\s+\+\d+\b/, 'NSIS hooks 不得使用脆弱的相对偏移跳转');

  // 升级安装必须把随包插件/技能清空重建：安装器只覆盖同名文件，上一版下架的内置插件会留在
  // resources\plugins 里继续被当内置项列出（内置项没有卸载入口，用户清不掉）。
  const guardIndex = hooks.indexOf('!insertmacro CheckIfAppIsRunning');
  const pluginsWipeIndex = hooks.indexOf('RMDir /r "$INSTDIR\\resources\\plugins"');
  const skillsWipeIndex = hooks.indexOf('RMDir /r "$INSTDIR\\resources\\skills"');
  assert.ok(pluginsWipeIndex > 0, '升级安装必须清掉上一版留下的内置插件包');
  assert.ok(skillsWipeIndex > 0, '升级安装必须清掉上一版留下的随包技能目录');
  assert.ok(
    pluginsWipeIndex < hooks.indexOf('NSIS_HOOK_POSTINSTALL'),
    '清理必须在安装包落文件之前的 PREINSTALL，不得在 POSTINSTALL 里删本次刚写下的 zip'
  );
  assert.ok(
    guardIndex >= 0 && guardIndex < pluginsWipeIndex && guardIndex < skillsWipeIndex,
    '删 resources 前必须先确认运行中的客户端已关闭，否则用户取消会把残破的安装目录留在盘上'
  );
});

test('gen-latest-yml.mjs 能为 Tauri NSIS 安装包生成与 updater.rs 兼容的 latest.yml', async (t) => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-latest-yml-'));
  t.after(() => fs.rmSync(tmpDir, { recursive: true, force: true }));

  const fakeSrc = path.join(tmpDir, `LX_${packageConfig.version}_x64-setup.exe`);
  const payload = Buffer.from('fake-tauri-nsis-installer-binary-payload');
  fs.writeFileSync(fakeSrc, payload);

  const outDir = path.join(tmpDir, 'release');
  const modUrl = pathToFileURL(path.join(frontendRoot, 'scripts/gen-latest-yml.mjs')).href;
  const { generateLatestYml } = await import(modUrl);

  const res = generateLatestYml({
    version: packageConfig.version,
    srcExe: fakeSrc,
    outDir,
    releaseDate: '2026-12-19T00:00:00.000Z',
  });

  const expectedSha512 = crypto.createHash('sha512').update(payload).digest('base64');
  assert.equal(res.targetName, `LX.Setup.${packageConfig.version}.exe`);
  assert.equal(res.sha512, expectedSha512);
  assert.equal(res.size, payload.length);
  assert.ok(fs.existsSync(res.targetExe));

  const yml = fs.readFileSync(res.ymlPath, 'utf8');
  assert.match(yml, new RegExp(`^version: ${packageConfig.version.replaceAll('.', '\\.')}$`, 'm'));
  assert.match(yml, new RegExp(`- url: LX\\.Setup\\.${packageConfig.version.replaceAll('.', '\\.')}\\.exe`));
  assert.match(yml, new RegExp(`path: LX\\.Setup\\.${packageConfig.version.replaceAll('.', '\\.')}\\.exe`));
  assert.ok(yml.includes(`sha512: ${expectedSha512}`));
});
