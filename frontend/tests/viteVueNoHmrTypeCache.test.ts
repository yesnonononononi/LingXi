/**
 * 回归守卫：Vite 关闭 HMR（`server.hmr: false`）后，外部 `.ts` 类型文件变更时必须同步失效
 * `@vue/compiler-sfc` 的类型 AST 缓存与相关 `.vue` 模块图，否则手动刷新后会报
 * `Unresolvable type reference or unsupported built-in utility type`。
 */
import assert from 'node:assert/strict';
import {mkdirSync, rmSync, writeFileSync} from 'node:fs';
import {dirname, resolve} from 'node:path';
import {test} from 'node:test';
import {fileURLToPath} from 'node:url';
import {createServer} from 'vite';

const here = dirname(fileURLToPath(import.meta.url));
const frontendDir = resolve(here, '..');

test('server.hmr=false 时修改外部类型文件后，SFC 重新编译能解析新增与变更的类型定义', async () => {
  const tmpDir = resolve(frontendDir, 'src', `.tmp-vite-type-cache-test-${process.pid}`);
  const typesPath = resolve(tmpDir, 'slotTypes.ts');
  const compAPath = resolve(tmpDir, 'CompA.vue');
  const compBPath = resolve(tmpDir, 'CompB.vue');

  mkdirSync(tmpDir, {recursive: true});
  writeFileSync(
    typesPath,
    'export interface AProps {\n  a: string;\n}\n',
    'utf8',
  );
  writeFileSync(
    compAPath,
    `<script setup lang="ts">\nimport type {AProps} from './slotTypes';\ndefineProps<AProps>();\n</script>\n<template><div>{{ a }}</div></template>\n`,
    'utf8',
  );
  writeFileSync(
    compBPath,
    `<script setup lang="ts">\nimport type {BProps} from './slotTypes';\ndefineProps<BProps>();\n</script>\n<template><div>{{ b }}</div></template>\n`,
    'utf8',
  );

  const server = await createServer({
    root: frontendDir,
    configFile: resolve(frontendDir, 'vite.config.ts'),
    logLevel: 'silent',
    optimizeDeps: {noDiscovery: true},
    server: {port: 0, middlewareMode: true},
  });

  try {
    const relA = `/src/.tmp-vite-type-cache-test-${process.pid}/CompA.vue`;
    const relB = `/src/.tmp-vite-type-cache-test-${process.pid}/CompB.vue`;

    // 1. 首次编译 CompA，使 @vue/compiler-sfc 缓存 slotTypes.ts 的旧 AST
    const firstA = await server.transformRequest(relA);
    assert.ok(firstA && firstA.code.includes('a:'), '首次编译 CompA 应成功');

    // 2. 在外部类型文件新增 BProps 并扩展 AProps，模拟 hmr=false 下仅触发 watcher change
    writeFileSync(
      typesPath,
      'export interface AProps {\n  a: string;\n  extra: boolean;\n}\nexport interface BProps {\n  b: number;\n}\n',
      'utf8',
    );
    server.watcher.emit('change', typesPath);

    // 3. 新组件引用新增类型 BProps：不得报 Unresolvable type reference
    const compiledB = await server.transformRequest(relB);
    assert.ok(compiledB && compiledB.code.includes('b:'), 'CompB 应解析到新增的 BProps');

    // 4. 已编译过的 CompA 在重新请求时应重新编译并包含新增字段 extra
    const refreshedA = await server.transformRequest(relA);
    assert.ok(refreshedA && refreshedA.code.includes('extra:'), 'CompA 重新编译应反映 AProps 的新增字段');
  } finally {
    await server.close();
    rmSync(tmpDir, {recursive: true, force: true});
  }
});
