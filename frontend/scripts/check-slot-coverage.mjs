#!/usr/bin/env node
/**
 * 槽位全覆盖与双向一致性门禁（C3）：
 *   1. 模板中每个 `<SlotOutlet name="...">` 必须在 `SlotMap` 中有声明（禁止幽灵出口）；
 *   2. `SlotMap` 中声明的 UI 槽位必须在源码中有挂载点（禁止声明了却从未挂载的死槽位）。
 *
 * 用法：
 *   node scripts/check-slot-coverage.mjs --selftest   # 正对照自检
 *   node scripts/check-slot-coverage.mjs              # 扫描全仓
 */
import assert from 'node:assert/strict';
import {readdirSync, readFileSync} from 'node:fs';
import {dirname, join, resolve} from 'node:path';
import {fileURLToPath, pathToFileURL} from 'node:url';

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const srcRoot = resolve(frontendRoot, 'src');

/** 非 <SlotOutlet> 渲染的纯数据/偏好/链式槽位豁免列表。 */
const NON_OUTLET_SLOTS = new Set([
  'app.background.image',
  'conversation.chat.node',
  'settings.section',
]);

function walkFiles(dir, exts, out = []) {
  for (const dirent of readdirSync(dir, {withFileTypes: true})) {
    if (dirent.name === 'node_modules' || dirent.name.startsWith('.')) continue;
    const full = join(dir, dirent.name);
    if (dirent.isDirectory()) {
      walkFiles(full, exts, out);
    } else if (exts.some(ext => dirent.name.endsWith(ext))) {
      out.push(full);
    }
  }
  return out;
}

function extractSlotMapBody(content) {
  const match = content.match(/interface\s+SlotMap\s*\{/);
  if (!match || match.index == null) return '';
  let depth = 1;
  let i = match.index + match[0].length;
  const start = i;
  while (i < content.length && depth > 0) {
    const ch = content[i];
    if (ch === '{') depth += 1;
    else if (ch === '}') depth -= 1;
    i += 1;
  }
  return depth === 0 ? content.slice(start, i - 1) : '';
}

export function extractDeclaredSlots(pointsFiles) {
  const declared = new Set();
  for (const {content} of pointsFiles) {
    const body = extractSlotMapBody(content);
    if (!body) continue;
    for (const hit of body.matchAll(/^\s*'([a-zA-Z0-9._-]+)'\s*:/gm)) {
      declared.add(hit[1]);
    }
  }
  return declared;
}

export function extractMountedOutlets(sourceFiles) {
  const mounted = new Set();
  for (const {content} of sourceFiles) {
    // 1. 静态 <SlotOutlet ... name="xxx" ...>（排除 :name="row.slotName" 动态绑定）
    for (const hit of content.matchAll(/<SlotOutlet\b[^>]*?(?<!:)\bname="([a-zA-Z0-9._-]+)"/gs)) {
      mounted.add(hit[1]);
    }
    // 2. 动态 :name="resolveSlotName(...)" 映射表里的返回值
    const fnMatch = content.match(/const\s+resolveSlotName\s*=[\s\S]*?return\s+undefined;\s*\};/);
    if (fnMatch) {
      for (const hit of fnMatch[0].matchAll(/return\s+'([a-zA-Z0-9._-]+)'/g)) {
        mounted.add(hit[1]);
      }
    }
  }
  return mounted;
}

export function extractRuntimeRegisteredSlots(pointsFiles, bundleContent = '') {
  const registered = new Set();
  for (const {content} of pointsFiles) {
    const body = extractSlotMapBody(content);
    const outsideSlotMap = body ? content.replace(body, '') : content;
    for (const hit of outsideSlotMap.matchAll(/'([a-zA-Z0-9._-]+)'/g)) {
      registered.add(hit[1]);
    }
  }
  for (const hit of bundleContent.matchAll(/declareSlot\(\s*'([a-zA-Z0-9._-]+)'/g)) {
    registered.add(hit[1]);
  }
  return registered;
}

export function checkCoverage(pointsFiles, sourceFiles, bundleContent) {
  const declared = extractDeclaredSlots(pointsFiles);
  const mounted = extractMountedOutlets(sourceFiles);

  const danglingOutlets = [...mounted].filter(name => !declared.has(name)).sort();
  const unmountedSlots = [...declared]
    .filter(name => !NON_OUTLET_SLOTS.has(name) && !mounted.has(name))
    .sort();
  let unregisteredSlots = [];
  if (typeof bundleContent === 'string') {
    const runtimeRegistered = extractRuntimeRegisteredSlots(pointsFiles, bundleContent);
    unregisteredSlots = [...declared].filter(name => !runtimeRegistered.has(name)).sort();
  }

  return {declaredCount: declared.size, mountedCount: mounted.size, danglingOutlets, unmountedSlots, unregisteredSlots};
}

function runSelftest() {
  const goodPoints = [{content: `interface SlotMap {\n  'demo.panel': { kind: 'single' };\n}\nexport const DEMO_SLOTS = ['demo.panel'] as const;`}];
  const goodSources = [{content: `<SlotOutlet name="demo.panel" kind="single" />`}];
  const goodRes = checkCoverage(goodPoints, goodSources, '');
  assert.deepEqual(goodRes.danglingOutlets, []);
  assert.deepEqual(goodRes.unmountedSlots, []);
  assert.deepEqual(goodRes.unregisteredSlots, []);

  // 负对照 1：模板挂载了未声明的槽位
  const danglingRes = checkCoverage(goodPoints, [
    {content: `<SlotOutlet name="demo.panel" /><SlotOutlet name="ghost.outlet" />`},
  ], '');
  assert.deepEqual(danglingRes.danglingOutlets, ['ghost.outlet']);

  // 负对照 2：SlotMap 声明了但全仓未挂载
  const unmountedRes = checkCoverage(
    [{content: `interface SlotMap {\n  'demo.panel': { kind: 'single' };\n  'dead.slot': { kind: 'single' };\n}\nexport const DEMO_SLOTS = ['demo.panel', 'dead.slot'] as const;`}],
    goodSources,
    '',
  );
  assert.deepEqual(unmountedRes.unmountedSlots, ['dead.slot']);

  // 负对照 3：SlotMap 声明了但漏进运行时声明数组（导致运行期未 declareSlot）
  const unregisteredRes = checkCoverage(
    [{content: `interface SlotMap {\n  'demo.panel': { kind: 'single' };\n  'missed.runtime': { kind: 'single' };\n}\nexport const DEMO_SLOTS = ['demo.panel'] as const;`}],
    [{content: `<SlotOutlet name="demo.panel" /><SlotOutlet name="missed.runtime" />`}],
    '',
  );
  assert.deepEqual(unregisteredRes.unregisteredSlots, ['missed.runtime']);

  console.log('[check-slot-coverage] selftest passed');
}

function main() {
  if (process.argv.includes('--selftest')) {
    runSelftest();
    return;
  }
  const pointsDir = resolve(srcRoot, 'extensions/points');
  const pointsFiles = walkFiles(pointsDir, ['.ts']).map(file => ({
    file,
    content: readFileSync(file, 'utf8'),
  }));
  const sourceFiles = walkFiles(srcRoot, ['.vue', '.ts']).map(file => ({
    file,
    content: readFileSync(file, 'utf8'),
  }));
  const bundleContent = readFileSync(resolve(srcRoot, 'extensions/bundle.ts'), 'utf8');

  const res = checkCoverage(pointsFiles, sourceFiles, bundleContent);
  if (res.danglingOutlets.length > 0 || res.unmountedSlots.length > 0 || res.unregisteredSlots.length > 0) {
    if (res.danglingOutlets.length > 0) {
      console.error('[check-slot-coverage] 未声明的 SlotOutlet:', res.danglingOutlets);
    }
    if (res.unmountedSlots.length > 0) {
      console.error('[check-slot-coverage] 已声明但未挂载的槽位:', res.unmountedSlots);
    }
    if (res.unregisteredSlots.length > 0) {
      console.error('[check-slot-coverage] SlotMap 已声明但漏入运行时注册清单的槽位:', res.unregisteredSlots);
    }
    process.exit(1);
  }
  console.log(`[check-slot-coverage] passed (declared=${res.declaredCount}, mounted=${res.mountedCount})`);
}

if (process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url) {
  main();
}
