#!/usr/bin/env node
/**
 * LingXi 插件 CLI：
 *   lx-plugin validate <dir>            校验 manifest v3 与包内路径边界
 *   lx-plugin pack <dir> [--out file]   校验并打包为标准 zip (.lxplugin)
 */
import {createHash} from 'node:crypto';
import {existsSync, mkdirSync, readdirSync, readFileSync, realpathSync, statSync, writeFileSync} from 'node:fs';
import {dirname, join, relative, resolve} from 'node:path';
import {pathToFileURL} from 'node:url';
import {deflateRawSync} from 'node:zlib';

const PLUGIN_ID_RE = /^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$/;

function sanitizeRelativePath(raw) {
  if (typeof raw !== 'string') return null;
  const normalized = raw.replace(/\\/g, '/').trim().replace(/^\.\//, '');
  if (!normalized || normalized.startsWith('/') || /^[a-zA-Z]:/.test(normalized)) return null;
  const segments = normalized.split('/');
  if (segments.some(seg => !seg || seg === '.' || seg === '..' || seg.startsWith('.'))) return null;
  return normalized;
}

export function validatePluginDir(dir) {
  const resolvedDir = resolve(dir);
  const manifestPath = join(resolvedDir, 'manifest.json');
  if (!existsSync(manifestPath)) {
    throw new Error(`目录中缺少 manifest.json：${resolvedDir}`);
  }
  const raw = JSON.parse(readFileSync(manifestPath, 'utf8'));
  if (!raw || typeof raw !== 'object') {
    throw new Error('manifest.json 必须是 JSON 对象');
  }
  if (raw.schemaVersion !== 3) {
    throw new Error(`manifest.json 的 schemaVersion 必须为 3（当前：${String(raw.schemaVersion)}）`);
  }
  if (typeof raw.id !== 'string' || !PLUGIN_ID_RE.test(raw.id.trim()) || raw.id.includes('..')) {
    throw new Error(`非法的插件 id：${String(raw.id)}`);
  }
  if (typeof raw.name !== 'string' || !raw.name.trim()) {
    throw new Error('manifest.json 缺少有效的 name');
  }
  if (typeof raw.version !== 'string' || !raw.version.trim()) {
    throw new Error('manifest.json 缺少有效的 version');
  }
  if (raw.backend !== undefined && raw.backend !== null) {
    throw new Error('本版本暂不支持后端插件（backend 必须为 null）');
  }

  const rawMain = raw.frontend && typeof raw.frontend === 'object' ? raw.frontend.main : undefined;
  if (rawMain !== undefined) {
    const safeMain = sanitizeRelativePath(rawMain);
    if (!safeMain) {
      throw new Error(`frontend.main 路径非法：${String(rawMain)}`);
    }
    const entryPath = resolve(resolvedDir, safeMain);
    if (!existsSync(entryPath) || !statSync(entryPath).isFile()) {
      throw new Error(`插件入口文件不存在：${safeMain}`);
    }
    const realRoot = realpathSync(resolvedDir);
    const realEntry = realpathSync(entryPath);
    if (!realEntry.startsWith(realRoot)) {
      throw new Error(`插件入口路径越界：${safeMain}`);
    }
  }

  if (raw.contributes !== undefined) {
    if (!raw.contributes || typeof raw.contributes !== 'object' || Array.isArray(raw.contributes)) {
      throw new Error('manifest.json 的 contributes 必须是对象');
    }
    for (const key of ['themes', 'settings.section', 'commands', 'canvasImage']) {
      if (raw.contributes[key] !== undefined && !Array.isArray(raw.contributes[key])) {
        throw new Error(`contributes.${key} 必须是数组`);
      }
    }
  }

  return raw;
}

function collectFiles(rootDir, currentDir = rootDir, list = []) {
  for (const dirent of readdirSync(currentDir, {withFileTypes: true})) {
    if (dirent.name.startsWith('.') || dirent.name === 'node_modules') continue;
    const full = join(currentDir, dirent.name);
    if (dirent.isDirectory()) {
      collectFiles(rootDir, full, list);
    } else if (dirent.isFile()) {
      list.push(full);
    }
  }
  return list;
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i += 1) {
    let c = i;
    for (let k = 0; k < 8; k += 1) {
      c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
    }
    table[i] = c >>> 0;
  }
  return table;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i += 1) {
    c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

/** 构造标准 PKZIP 归档字节流（零第三方依赖）。 */
function buildZip(entries) {
  const localParts = [];
  const centralParts = [];
  let offset = 0;

  for (const {name, data} of entries) {
    const nameBuf = Buffer.from(name, 'utf8');
    const crc = crc32(data);
    const compressed = deflateRawSync(data);

    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0, 6);
    local.writeUInt16LE(8, 8);
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    localParts.push(local, nameBuf, compressed);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    central.writeUInt32LE(0, 38);
    central.writeUInt32LE(offset, 42);
    centralParts.push(central, nameBuf);

    offset += local.length + nameBuf.length + compressed.length;
  }

  const centralBuf = Buffer.concat(centralParts);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);

  return Buffer.concat([...localParts, centralBuf, eocd]);
}

export function packPluginDir(dir, outFile) {
  const manifest = validatePluginDir(dir);
  const resolvedDir = resolve(dir);
  const files = collectFiles(resolvedDir).sort();
  const entries = files.map((file) => ({
    name: relative(resolvedDir, file).replace(/\\/g, '/'),
    data: readFileSync(file),
  }));
  const sha256ByFile = Object.fromEntries(
    entries.map((entry) => [entry.name, createHash('sha256').update(entry.data).digest('hex')]),
  );
  entries.push({
    name: 'checksums.json',
    data: Buffer.from(`${JSON.stringify(sha256ByFile, null, 2)}\n`, 'utf8'),
  });

  const targetOut = resolve(outFile ?? join(resolvedDir, `${manifest.id}-${manifest.version}.lxplugin`));
  mkdirSync(dirname(targetOut), {recursive: true});
  writeFileSync(targetOut, buildZip(entries));
  return {outFile: targetOut, fileCount: entries.length, manifest};
}

function main() {
  const [cmd, dir, ...rest] = process.argv.slice(2);
  if (cmd === 'validate' && dir) {
    const manifest = validatePluginDir(dir);
    console.log(`[lx-plugin] validate ok: ${manifest.id}@${manifest.version} (schema v${manifest.schemaVersion})`);
    return;
  }
  if (cmd === 'pack' && dir) {
    const outIdx = rest.indexOf('--out');
    const outFile = outIdx >= 0 ? rest[outIdx + 1] : undefined;
    const res = packPluginDir(dir, outFile);
    console.log(`[lx-plugin] packed ${res.fileCount} files -> ${res.outFile}`);
    return;
  }
  console.error('用法: lx-plugin <validate|pack> <dir> [--out file]');
  process.exit(2);
}

if (process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url) {
  main();
}
