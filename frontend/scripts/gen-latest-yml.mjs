#!/usr/bin/env node
/**
 * 将 Tauri NSIS 构建产物整理为统一发布目录，并生成兼容旧版与 Tauri 版客户端的 `latest.yml`。
 *
 * 作用：
 * 1. 复制 `src-tauri/target/release/bundle/nsis/LX_${version}_x64-setup.exe`
 *    到 `release/LX.Setup.${version}.exe`（与历史发布资产命名完全兼容，保证老版本客户端无缝升级）。
 * 2. 计算安装包 SHA-512（base64）与字节大小，生成 `release/latest.yml` 供 `updater.rs` 与 `sign-update.mjs` 读取。
 *
 * 用法：
 *   node scripts/gen-latest-yml.mjs [--version=0.0.34] [--src=<nsis.exe>] [--out-dir=release]
 */

import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(__dirname, '..');

export function generateLatestYml({ version, srcExe, outDir, releaseDate } = {}) {
  const pkg = JSON.parse(fs.readFileSync(path.join(frontendRoot, 'package.json'), 'utf8'));
  const resolvedVersion = version || pkg.version;
  if (!resolvedVersion || !/^\d+\.\d+\.\d+/.test(resolvedVersion)) {
    throw new Error(`非法版本号: ${resolvedVersion}`);
  }

  const defaultSrc = path.join(
    frontendRoot,
    'src-tauri',
    'target',
    'release',
    'bundle',
    'nsis',
    `LX_${resolvedVersion}_x64-setup.exe`
  );
  const resolvedSrc = srcExe
    ? path.isAbsolute(srcExe)
      ? srcExe
      : path.resolve(frontendRoot, srcExe)
    : defaultSrc;

  if (!fs.existsSync(resolvedSrc)) {
    throw new Error(`找不到 Tauri NSIS 安装包: ${resolvedSrc}`);
  }

  const resolvedOutDir = outDir
    ? path.isAbsolute(outDir)
      ? outDir
      : path.resolve(frontendRoot, outDir)
    : path.join(frontendRoot, 'release');

  fs.mkdirSync(resolvedOutDir, { recursive: true });

  const targetName = `LX.Setup.${resolvedVersion}.exe`;
  const targetExe = path.join(resolvedOutDir, targetName);
  if (path.resolve(resolvedSrc) !== path.resolve(targetExe)) {
    fs.copyFileSync(resolvedSrc, targetExe);
  }

  const buf = fs.readFileSync(targetExe);
  const sha512 = crypto.createHash('sha512').update(buf).digest('base64');
  const size = buf.length;
  const isoDate = releaseDate || new Date().toISOString();

  const yml = [
    `version: ${resolvedVersion}`,
    'files:',
    `  - url: ${targetName}`,
    `    sha512: ${sha512}`,
    `    size: ${size}`,
    `path: ${targetName}`,
    `sha512: ${sha512}`,
    `releaseDate: '${isoDate}'`,
    '',
  ].join('\n');

  const ymlPath = path.join(resolvedOutDir, 'latest.yml');
  fs.writeFileSync(ymlPath, yml, 'utf8');

  return {
    version: resolvedVersion,
    targetName,
    targetExe,
    ymlPath,
    sha512,
    size,
    releaseDate: isoDate,
  };
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const argv = process.argv.slice(2);
  const arg = (name) => {
    const hit = argv.find((a) => a.startsWith(`--${name}=`));
    return hit ? hit.slice(name.length + 3) : undefined;
  };
  try {
    const result = generateLatestYml({
      version: arg('version'),
      srcExe: arg('src'),
      outDir: arg('out-dir'),
    });
    console.log(`✅ 已生成发布产物与 latest.yml`);
    console.log(`   版本   : ${result.version}`);
    console.log(`   安装包 : ${result.targetExe} (${(result.size / (1024 * 1024)).toFixed(2)} MB)`);
    console.log(`   清单   : ${result.ymlPath}`);
    console.log(`   sha512 : ${result.sha512.slice(0, 24)}…`);
  } catch (err) {
    console.error(`\n❌ ${err.message}\n`);
    process.exit(1);
  }
}
