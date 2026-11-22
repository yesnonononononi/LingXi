#!/usr/bin/env node
/**
 * 安装包产物隔离门禁：确保 `frontend/dist` 中未打入 `plugins/` 源码或 `packages/plugin-sdk/`。
 */
import {existsSync} from 'node:fs';
import {dirname, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const distDir = resolve(frontendRoot, 'dist');

if (!existsSync(distDir)) {
  console.error('[check-plugins-not-shipped] frontend/dist 不存在，请先执行 npm run build');
  process.exit(1);
}

const forbidden = [
  resolve(distDir, 'plugins'),
  resolve(distDir, 'plugin-sdk'),
  resolve(distDir, 'packages'),
];

const leaked = forbidden.filter(target => existsSync(target));
if (leaked.length > 0) {
  console.error('[check-plugins-not-shipped] 发现未隔离目录进入 dist：', leaked);
  process.exit(1);
}

console.log('[check-plugins-not-shipped] dist 产物隔离校验通过');
