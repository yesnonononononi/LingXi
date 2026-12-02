/**
 * 插件构建脚手架：把 `plugins/<id>/src/index.ts` 编译成宿主能直接加载的单文件产物。
 *
 * <p>为什么要这层：宿主用 Blob/data URL `import()` 执行插件，所以插件必须是**单文件 ESM、
 * 无外部 import**；而样式需要构建期 CSS Modules 哈希才不外溢。这两件事都只能在构建期解决。</p>
 *
 * <p>为什么配置内联在这里、插件目录不放 `vite.config.ts`：构建参数就是产物契约（C-1…C-7）
 * 的一部分。散到每个插件里，迟早有人改 `cssCodeSplit` 或加 `external` 把契约弄坏，
 * 而门禁读的是产物，改配置的人根本不知道自己越界了。</p>
 *
 * <p><b>Vue 不打包</b>：插件的 `import ... from 'vue'` 被映射到 `globalThis.LingXi.vue` 的替身模块，
 * 所有渲染助手都来自宿主同一份运行时；各打包一份 Vue 会让响应式分裂，组件挂进宿主树直接失效。</p>
 *
 * <p>第三方依赖（`moveable` 这类）可以 import：`resolve.modules` 放开到宿主已声明的
 * `frontend/node_modules`，命中的包一律打进单文件产物。</p>
 *
 * <p>源码可以写 `.vue` 单文件组件：`@vitejs/plugin-vue` 在这里作为**唯一**编译器配置，
 * `&lt;style scoped&gt;` 仍走 CSS Modules 哈希类名。SFC 里 `import ... from 'vue'` 照样被拒，
 * 组件运行期拿的是宿主注入的 Vue。</p>
 */
import {createHash} from 'node:crypto';
import fs from 'node:fs';
import {createRequire} from 'node:module';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import vue from '@vitejs/plugin-vue';
import {build} from 'vite';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(HERE, '..');
const REPO_ROOT = path.resolve(FRONTEND_ROOT, '..');
const PLUGINS_ROOT = path.join(REPO_ROOT, 'plugins');

/** 宿主入口上限 5MB（`plugins-manager.cjs` 的 MAX_ENTRY_BYTES）；CSS 另给 1MB。 */
export const MAX_JS_BYTES = 5 * 1024 * 1024;
export const MAX_CSS_BYTES = 1024 * 1024;
export const ENTRY_FILE = 'dist/index.js';
export const STYLES_FILE = 'dist/index.css';
export const SOURCE_HASH_MARK = '#bundle-source-hash:';

/**
 * 源文件树的内容哈希（路径 + 内容，按路径排序）。
 *
 * <p>只算 `src/`：`manifest.json` 属于身份元数据，改它不该让产物被判「过期」。</p>
 *
 * <p><b>换行先归一</b>：Windows 工作区按 `core.autocrlf=true` 落成 CRLF、CI 的 Linux 落成 LF，
 * 同一份提交在两边读出来的字节不同。直接哈希原始字节的话，本地构建出的产物在 CI 里永远被判
 * 「产物与源码不一致」（2026-12 实际事故：desktop-pet 在 CI 上 dist=f319d963 src=3f9c2fab）。
 * 二进制（前 8000 字节含 NUL）保持原样，文本按 LF 归一，判据就与签出口径无关了。</p>
 */
export function hashSourceTree(srcDir) {
  const files = [];
  const walk = (dir) => {
    for (const entry of fs.readdirSync(dir, {withFileTypes: true}).sort((a, b) => a.name.localeCompare(b.name))) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) walk(full);
      else files.push(full);
    }
  };
  walk(srcDir);
  const hash = createHash('sha1');
  for (const file of files) {
    hash.update(path.relative(srcDir, file).split(path.sep).join('/'));
    hash.update('\0');
    hash.update(normalizeForHash(fs.readFileSync(file)));
    hash.update('\0');
  }
  return hash.digest('hex');
}

/**
 * 归一化待哈希的内容：文本统一成 LF，二进制原样返回。
 *
 * @param {Buffer} buffer 文件内容。
 * @returns {Buffer} 归一化后的内容。
 */
function normalizeForHash(buffer) {
  const head = buffer.subarray(0, Math.min(buffer.length, 8000));
  if (head.includes(0)) return buffer;
  return Buffer.from(buffer.toString('utf8').replace(/\r\n/g, '\n'), 'utf8');
}

/** 列出可构建的插件目录：必须有 `src/index.ts`。`_` 开头的模板也构建，用来验证脚手架本身。 */
export function listPluginDirs(root = PLUGINS_ROOT) {
  if (!fs.existsSync(root)) return [];
  return fs
    .readdirSync(root, {withFileTypes: true})
    .filter(entry => entry.isDirectory() && !entry.name.startsWith('.'))
    .map(entry => path.join(root, entry.name))
    .filter(dir => fs.existsSync(path.join(dir, 'src', 'index.ts')))
    .sort();
}

/** manifest 声明的入口/样式必须与产物布局一致；这里只校验，不替作者改文件。 */
function assertManifest(dir) {
  const manifestPath = path.join(dir, 'manifest.json');
  if (!fs.existsSync(manifestPath)) throw new Error(`${path.basename(dir)}: 缺少 manifest.json`);
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  const frontend = manifest.frontend ?? {};
  if (frontend.main !== ENTRY_FILE) {
    throw new Error(
      `${path.basename(dir)}: manifest.frontend.main 必须是 "${ENTRY_FILE}"，当前为 ${JSON.stringify(frontend.main ?? null)}`,
    );
  }
  if (frontend.styles != null && frontend.styles !== STYLES_FILE) {
    throw new Error(
      `${path.basename(dir)}: manifest.frontend.styles 必须是 "${STYLES_FILE}"，当前为 ${JSON.stringify(frontend.styles)}`,
    );
  }
  return manifest;
}

/** 把源哈希写进产物第一行：门禁据此判断「dist 是不是这份 src 的产物」。 */
function stampSourceHash(entryPath, srcDir) {
  const hash = hashSourceTree(srcDir);
  const body = fs.readFileSync(entryPath, 'utf8').replace(/^\/\* #bundle-source-hash: [0-9a-f]+ \*\/\n/, '');
  fs.writeFileSync(entryPath, `/* ${SOURCE_HASH_MARK} ${hash} */\n${body}`);
  return hash;
}

/** 按宿主 `frontend/package.json` 的解析规则找裸包：插件目录没有 node_modules，但可以复用宿主依赖。 */
const hostRequire = createRequire(path.join(FRONTEND_ROOT, 'package.json'));

/**
 * 让插件能 `import Moveable from 'moveable'` 这类裸包名。
 *
 * <p>插件目录没有自己的 node_modules，默认解析不到任何第三方包；这里按宿主的解析规则找，
 * 命中后一律**打进单文件产物**（不设 external，产物契约不变）。</p>
 *
 * <p>`vue` 例外，必须保持「解析不到」：插件若各打包一份 Vue，响应式与组件实例会与宿主分裂，
 * 挂进宿主树直接失效。Vue 只能经 `globalThis.LingXi.vue` 取。</p>
 */
/**
 * 裸包解析到 CJS 主入口时改走 `package.json` 的 `module` 入口。
 *
 * <p>Node 的 CJS 解析规则只认 `main`，而宿主应用侧（Vite）用的是 ESM 入口。若照 `main` 打进产物，
 * 那份 CJS 包装层的 `exports.default = X` 会在函数对象上撞到只读的 `default`，模块一 import 就抛错
 * （`moveable` 就是这么炸的）。这里与宿主保持同一口径：优先 ESM，找不到才退回 CJS。</p>
 */
function preferEsmEntry(resolvedPath) {
  if (!resolvedPath.includes(`${path.sep}node_modules${path.sep}`)) return resolvedPath;
  if (!/\.c?js$/.test(resolvedPath)) return resolvedPath;
  let dir = path.dirname(resolvedPath);
  for (let depth = 0; depth < 6; depth += 1) {
    const pkgFile = path.join(dir, 'package.json');
    if (fs.existsSync(pkgFile)) {
      const pkg = JSON.parse(fs.readFileSync(pkgFile, 'utf8'));
      const relative = path.relative(dir, resolvedPath).split(path.sep).join('/');
      const esmEntry = typeof pkg.module === 'string' ? pkg.module : '';
      if (esmEntry && pkg.main && relative === String(pkg.main).replace(/^\.\//, '')) {
        const target = path.join(dir, esmEntry);
        return fs.existsSync(target) ? target : resolvedPath;
      }
      return resolvedPath;
    }
    const parent = path.dirname(dir);
    if (parent === dir) break;
    dir = parent;
  }
  return resolvedPath;
}

/**
 * 插件构建期依赖声明：插件自己 `package.json` 的 `devDependencies`。
 *
 * <p>为什么要声明：前端产物会把依赖内联进单文件，所以构建时得从宿主 node_modules 里取源码。
 * 但「悄悄用宿主的包」意味着宿主哪天删掉/升级它，插件要到下次构建才发现 —— 而那时已经发版了。
 * 显式声明把这条约束提前到构建期，且报错能直接告诉作者该写哪一行。</p>
 */
function readDeclaredDevDependencies(dir) {
  const pkgPath = path.join(dir, 'package.json');
  if (!fs.existsSync(pkgPath)) return {};
  const pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
  const deps = pkg && typeof pkg.devDependencies === 'object' && pkg.devDependencies ? pkg.devDependencies : {};
  return deps;
}

/** 裸说明符 → 包名（`@scope/name/sub` 取前两段，其余取第一段）。 */
function toPackageName(specifier) {
  const parts = String(specifier).split('/');
  return specifier.startsWith('@') ? parts.slice(0, 2).join('/') : parts[0];
}

/**
 * 拆掉 `?inline` / `?raw` 这类查询串再交给 Node 解析。
 *
 * <p>插件要把第三方的 CSS 以字符串取进来（xterm 的样式表必须运行时注入，进产物样式表会被
 * C-3 判成裸类名），而 `require.resolve('@xterm/xterm/css/xterm.css?inline')` 必然抛错。
 * 查询串是 Vite 的语义，解析时剥掉、返回时原样带上。</p>
 */
function splitQuery(specifier) {
  const index = specifier.indexOf('?');
  return index < 0 ? [specifier, ''] : [specifier.slice(0, index), specifier.slice(index)];
}

function hostDependencyResolver(pluginName, declared) {
  return {
    name: 'lx-plugin-declared-deps',
    async resolveId(source) {
      if (!source || source.startsWith('.') || source.startsWith('/') || source.startsWith('\0')) return null;
      if (source === 'vue' || source.startsWith('vue/')) return null;
      // 带协议的（`data:`、`node:`、`http:`）与虚拟模块都不碰
      if (/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(source)) return null;
      const packageName = toPackageName(source);
      if (!Object.prototype.hasOwnProperty.call(declared, packageName)) {
        throw new Error(
          `${pluginName}: 插件 import 了未声明的依赖 "${packageName}"，` +
            '请在插件 package.json 的 devDependencies 里声明它（构建时会被内联进产物）',
        );
      }
      const [bareSpecifier, query] = splitQuery(source);
      try {
        return preferEsmEntry(hostRequire.resolve(bareSpecifier)) + query;
      } catch {
        throw new Error(`${pluginName}: 已声明依赖 "${packageName}"，但宿主环境里解析不到（先在 frontend 下安装它）`);
      }
    },
  };
}

/**
 * 宿主 Vue 运行时替身：`import {ref} from 'vue'` 在插件里解析到它。
 *
 * <p>为什么不是「解析失败」：`.vue` 单文件组件的编译产物**必然**从 `vue` 导入（`createElementVNode`
 * 这类渲染助手），一刀切拒绝 Vite 就让插件写不了 SFC。替身不打包 Vue，只把导出映射到
 * `globalThis.LingXi.vue` —— 响应式依旧是宿主那唯一一份，契约里「不许各打包一份 Vue」仍然成立。</p>
 *
 * <p>导出名按宿主 Vue 运行时实际导出生成，别手写清单：手写的迟早漏掉编译器新加的助手。</p>
 */
const HOST_VUE_ID = '\0lx-host-vue-shim';

async function hostVueShim() {
  const vueModule = await import('vue');
  const names = Object.keys(vueModule).filter(name => name !== 'default' && /^[A-Za-z_$][\w$]*$/.test(name));
  const body = [
    "const host = globalThis.LingXi && globalThis.LingXi.vue;",
    "if (!host) throw new Error('插件需要宿主 Vue 运行时：globalThis.LingXi.vue 不可用');",
    ...names.map(name => `export const ${name} = host.${name};`),
    'export default host;',
  ].join('\n');
  return {
    name: 'lx-plugin-host-vue',
    resolveId(source) {
      return source === 'vue' ? HOST_VUE_ID : null;
    },
    load(id) {
      return id === HOST_VUE_ID ? body : null;
    },
  };
}

export async function buildPlugin(dir) {
  const name = path.basename(dir);
  const srcDir = path.join(dir, 'src');
  const distDir = path.join(dir, 'dist');
  const manifest = assertManifest(dir);
  const declaredDeps = readDeclaredDevDependencies(dir);

  await build({
    root: dir,
    configFile: false,
    logLevel: 'warn',
    build: {
      outDir: distDir,
      emptyOutDir: true,
      cssCodeSplit: false,
      target: 'chrome120',
      assetsInlineLimit: 1024 * 1024,
      lib: {
        entry: path.join(srcDir, 'index.ts'),
        formats: ['es'],
        fileName: () => 'index.js',
        cssFileName: 'index',
      },
      rollupOptions: {output: {inlineDynamicImports: true, sourcemap: false}},
    },
    css: {
      modules: {
        localsConvention: 'camelCaseOnly',
        generateScopedName: 'lx-[name]-[local]-[hash:base64:5]',
      },
    },
    plugins: [vue(), hostVueShim(), hostDependencyResolver(name, declaredDeps)],
  });

  const entryPath = path.join(distDir, 'index.js');
  if (!fs.existsSync(entryPath)) throw new Error(`${name}: 构建没有产出 ${ENTRY_FILE}`);
  const jsBytes = fs.statSync(entryPath).size;
  if (jsBytes > MAX_JS_BYTES) throw new Error(`${name}: 入口 ${jsBytes} 字节超过上限 ${MAX_JS_BYTES}`);

  const stylesPath = path.join(distDir, 'index.css');
  const hasStyles = fs.existsSync(stylesPath);
  if (hasStyles && fs.statSync(stylesPath).size > MAX_CSS_BYTES) {
    throw new Error(`${name}: CSS 超过上限 ${MAX_CSS_BYTES}`);
  }
  if (hasStyles && manifest.frontend?.styles !== STYLES_FILE) {
    throw new Error(`${name}: 有 CSS 产物但 manifest 没声明 frontend.styles = "${STYLES_FILE}"`);
  }

  const hash = stampSourceHash(entryPath, srcDir);

  const windows = Array.isArray(manifest.contributes?.windows) ? manifest.contributes.windows : [];
  const builtWindowEntries = new Set();
  for (const winSpec of windows) {
    const winEntryRel = typeof winSpec?.entry === 'string' ? winSpec.entry.replace(/^\.?\//, '') : '';
    if (!winEntryRel || builtWindowEntries.has(winEntryRel)) continue;
    builtWindowEntries.add(winEntryRel);
    const baseName = path.posix.basename(winEntryRel, path.posix.extname(winEntryRel));
    const winSrc = path.join(srcDir, `${baseName}.ts`);
    if (!fs.existsSync(winSrc)) {
      throw new Error(`${name}: contributes.windows[${winSpec.id}] 声明了 ${winEntryRel}，但缺少源码 src/${baseName}.ts`);
    }
    await build({
      root: dir,
      configFile: false,
      logLevel: 'warn',
      build: {
        outDir: distDir,
        emptyOutDir: false,
        cssCodeSplit: false,
        target: 'chrome120',
        assetsInlineLimit: 1024 * 1024,
        lib: {
          entry: winSrc,
          formats: ['es'],
          fileName: () => path.posix.basename(winEntryRel),
          cssFileName: baseName,
        },
        rollupOptions: {output: {inlineDynamicImports: true, sourcemap: false}},
      },
      css: {
        modules: {
          localsConvention: 'camelCaseOnly',
          generateScopedName: 'lx-[name]-[local]-[hash:base64:5]',
        },
      },
      plugins: [vue(), hostVueShim(), hostDependencyResolver(name, declaredDeps)],
    });
    const outWinPath = path.join(dir, winEntryRel);
    if (!fs.existsSync(outWinPath)) throw new Error(`${name}: 构建没有产出 ${winEntryRel}`);
    if (fs.statSync(outWinPath).size > MAX_JS_BYTES) {
      throw new Error(`${name}: 窗口入口 ${winEntryRel} 超过上限 ${MAX_JS_BYTES}`);
    }
    stampSourceHash(outWinPath, srcDir);
  }

  return {name, dir, jsBytes, hasStyles, sourceHash: hash};
}

async function main() {
  const filterIndex = process.argv.indexOf('--filter');
  const filter = filterIndex > 0 ? process.argv[filterIndex + 1] : undefined;
  let dirs = listPluginDirs();
  if (filter) dirs = dirs.filter(dir => path.basename(dir).includes(filter));
  if (dirs.length === 0) {
    console.log('[plugin-build] 没有找到可构建的插件（需要 src/index.ts）');
    return;
  }
  for (const dir of dirs) {
    const result = await buildPlugin(dir);
    console.log(
      `[plugin-build] ✓ ${result.name}  js=${(result.jsBytes / 1024).toFixed(1)}KB  css=${result.hasStyles ? 'yes' : 'no'}  hash=${result.sourceHash.slice(0, 8)}`,
    );
  }
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main().catch(error => {
    console.error(`[plugin-build] ✗ ${error instanceof Error ? error.message : String(error)}`);
    process.exitCode = 1;
  });
}
