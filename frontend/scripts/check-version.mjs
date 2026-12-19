#!/usr/bin/env node
/**
 * 版本号一致性守卫。
 *
 * 校验 package.json、src-tauri/tauri.conf.json、src-tauri/Cargo.toml 与
 * src-tauri/src/updater.rs 的版本与更新源配置保持一致。
 *
 * 用法：
 *   node scripts/check-version.mjs
 *   node scripts/check-version.mjs --expect-tag=v0.0.34
 *   node scripts/check-version.mjs --json
 */

import fs from 'fs';
import path from 'path';
import {fileURLToPath} from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(__dirname, '..');
const pkgPath = path.join(frontendRoot, 'package.json');
const tauriConfPath = path.join(frontendRoot, 'src-tauri', 'tauri.conf.json');
const cargoTomlPath = path.join(frontendRoot, 'src-tauri', 'Cargo.toml');
const updaterRsPath = path.join(frontendRoot, 'src-tauri', 'src', 'updater.rs');

const argv = process.argv.slice(2);
const asJson = argv.includes('--json');
const expectTag = argv.find((a) => a.startsWith('--expect-tag='))?.slice('--expect-tag='.length);

function parseVersion(raw) {
  if (typeof raw !== 'string') return null;
  const m = raw.trim().replace(/^v/i, '').match(/^(\d+)\.(\d+)\.(\d+)/);
  if (!m) return null;
  return { raw: raw.trim(), major: +m[1], minor: +m[2], patch: +m[3] };
}

function compare(a, b) {
  if (a.major !== b.major) return a.major - b.major;
  if (a.minor !== b.minor) return a.minor - b.minor;
  return a.patch - b.patch;
}

const problems = [];
const info = {};

if (!fs.existsSync(pkgPath)) {
  problems.push(`找不到 ${pkgPath}`);
} else {
  const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
  const version = parseVersion(pkg.version);
  info.packageVersion = pkg.version;

  if (!version) {
    problems.push(`package.json version 不是合法 SemVer: ${JSON.stringify(pkg.version)}`);
  }

  if (!fs.existsSync(tauriConfPath)) {
    problems.push(`找不到 ${tauriConfPath}`);
  } else {
    const tauriConf = JSON.parse(fs.readFileSync(tauriConfPath, 'utf8'));
    info.tauriVersion = tauriConf.version ?? null;
    if (tauriConf.version !== pkg.version) {
      problems.push(
        `src-tauri/tauri.conf.json version (${tauriConf.version}) 与 package.json (${pkg.version}) 不一致`
      );
    }
  }

  if (!fs.existsSync(cargoTomlPath)) {
    problems.push(`找不到 ${cargoTomlPath}`);
  } else {
    const cargoText = fs.readFileSync(cargoTomlPath, 'utf8');
    const m = cargoText.match(/^version\s*=\s*"([^"]+)"/m);
    info.cargoVersion = m ? m[1] : null;
    if (!m || m[1] !== pkg.version) {
      problems.push(
        `src-tauri/Cargo.toml version (${info.cargoVersion}) 与 package.json (${pkg.version}) 不一致`
      );
    }
  }

  if (!fs.existsSync(updaterRsPath)) {
    problems.push(`找不到 ${updaterRsPath} —— 无法验证客户端更新源配置。`);
  } else {
    const src = fs.readFileSync(updaterRsPath, 'utf8');
    const ownerMatch = src.match(/const UPDATE_FEED_OWNER:\s*&str\s*=\s*"([^"]+)"/);
    const repoMatch = src.match(/const UPDATE_FEED_REPO:\s*&str\s*=\s*"([^"]+)"/);
    if (!ownerMatch || !repoMatch) {
      problems.push('src-tauri/src/updater.rs 中未找到 UPDATE_FEED_OWNER / UPDATE_FEED_REPO 常量');
    } else {
      info.clientFeed = `${ownerMatch[1]}/${repoMatch[1]}`;
    }
  }
}

if (expectTag) {
  const tag = parseVersion(expectTag);
  info.tag = expectTag;
  if (!tag) {
    problems.push(`--expect-tag 不是合法版本: ${JSON.stringify(expectTag)}`);
  } else if (info.packageVersion && parseVersion(info.packageVersion)) {
    const pv = parseVersion(info.packageVersion);
    if (compare(pv, tag) !== 0) {
      problems.push(
        `tag (${expectTag}) 与 package.json version (${info.packageVersion}) 不一致。`
      );
    }
  }
}

if (asJson) {
  console.log(JSON.stringify({ ok: problems.length === 0, info, problems }, null, 2));
} else {
  console.log('[check-version] 版本一致性校验');
  console.log(`  package.json version : ${info.packageVersion ?? '(未知)'}`);
  console.log(`  tauri.conf.json      : ${info.tauriVersion ?? '(未知)'}`);
  console.log(`  Cargo.toml           : ${info.cargoVersion ?? '(未知)'}`);
  console.log(`  客户端 feed          : ${info.clientFeed ?? '(未解析)'}`);
  if (expectTag) console.log(`  git tag              : ${expectTag}`);

  if (problems.length === 0) {
    console.log('  ✅ 一致\n');
  } else {
    console.error('');
    for (const p of problems) console.error(`  ❌ ${p}`);
    console.error('');
  }
}

process.exit(problems.length === 0 ? 0 : 1);
