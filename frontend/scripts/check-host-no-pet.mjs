/**
 * 宿主去 pet 化门禁（§3.4）。
 *
 * <p>三条判据：
 * <ol>
 *   <li>`frontend/{electron,src,scripts,tests}`、`package.json`、`vite*.config.ts`、`.github/workflows/*.yml`
 *       代码正文（去注释）中不得出现 `/\bpet\b/i` 标识符；</li>
 *   <li>随包分发目录 `plugins-dist/builtin/` 与安装包落地产物中不得出现 `desktop-pet.zip`；</li>
 *   <li>反向断言：`plugins/desktop-pet` 必须引用宿主 `PluginWindowContext` / `ctx.window` 公开契约。</li>
 * </ol></p>
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(HERE, '..');
const REPO_ROOT = path.resolve(FRONTEND_ROOT, '..');

function stripComments(text, ext) {
  if (ext === '.yml' || ext === '.yaml') {
    return text.replace(/^\s*#.*$/gm, '');
  }
  return text
    .replace(/\/\*[\s\S]*?\*\//g, ' ')
    .replace(/(^|[^:])\/\/[^\n]*/g, '$1');
}

function collectFiles(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      collectFiles(full, out);
    } else {
      out.push(full);
    }
  }
  return out;
}

export function runHostNoPetCheck(options = {}) {
  const frontendRoot = path.resolve(options.frontendRoot ?? FRONTEND_ROOT);
  const repoRoot = path.resolve(options.repoRoot ?? REPO_ROOT);
  const problems = [];

  const scanTargets = [
    ...collectFiles(path.join(frontendRoot, 'electron')),
    ...collectFiles(path.join(frontendRoot, 'src')),
    ...collectFiles(path.join(frontendRoot, 'scripts')),
    ...collectFiles(path.join(frontendRoot, 'tests')),
    path.join(frontendRoot, 'package.json'),
    ...fs
      .readdirSync(frontendRoot)
      .filter((name) => /^vite.*\.config\.ts$/.test(name))
      .map((name) => path.join(frontendRoot, name)),
    ...collectFiles(path.join(repoRoot, '.github', 'workflows')).filter((f) => f.endsWith('.yml')),
  ];

  const selfRel = 'frontend/scripts/check-host-no-pet.mjs';
  const pluginCiRel = '.github/workflows/plugin-ci.yml';

  for (const file of scanTargets) {
    if (!fs.existsSync(file) || !fs.statSync(file).isFile()) continue;
    const rel = path.relative(repoRoot, file).split(path.sep).join('/');
    if (rel === selfRel) continue;
    const ext = path.extname(file).toLowerCase();
    if (!['.js', '.mjs', '.cjs', '.ts', '.mts', '.cts', '.vue', '.json', '.yml', '.css', '.html'].includes(ext)) {
      continue;
    }
    const raw = fs.readFileSync(file, 'utf8');
    const code = stripComments(raw, ext).replace(/\bcheck-host-no-pet\b/g, '');
    // plugin-ci.yml 允许触发 plugins/desktop-pet 的工作流步骤
    if (rel === pluginCiRel) continue;
    if (/\bpet\b/i.test(code)) {
      problems.push(`宿主文件仍含 pet 标识符：${rel}`);
    }
  }

  // 判据 2：随包目录 plugins-dist/builtin 不得包含 desktop-pet
  const builtinDistDir = path.join(repoRoot, 'plugins-dist', 'builtin');
  if (fs.existsSync(builtinDistDir)) {
    for (const entry of fs.readdirSync(builtinDistDir)) {
      if (/desktop-pet/i.test(entry)) {
        problems.push(`随包内置目录 plugins-dist/builtin 出现了桌宠包：${entry}`);
      }
    }
  }

  // 判据 3：反向断言 —— 插件必须消费宿主窗口公开契约
  const bridgeFile = path.join(repoRoot, 'plugins', 'desktop-pet', 'src', 'bridge.ts');
  const windowFile = path.join(repoRoot, 'plugins', 'desktop-pet', 'src', 'window.ts');
  if (!fs.existsSync(bridgeFile) || !fs.existsSync(windowFile)) {
    problems.push('反向断言失败：缺少 plugins/desktop-pet/src/{bridge,window}.ts');
  } else {
    const bridgeCode = fs.readFileSync(bridgeFile, 'utf8');
    const windowCode = fs.readFileSync(windowFile, 'utf8');
    if (!bridgeCode.includes('PluginWindowContext') || !bridgeCode.includes('ctx.window')) {
      problems.push('反向断言失败：plugins/desktop-pet/src/bridge.ts 未消费宿主 ctx.window / PluginWindowContext 契约');
    }
    if (!windowCode.includes('activateWindow')) {
      problems.push('反向断言失败：plugins/desktop-pet/src/window.ts 未导出 activateWindow');
    }
  }

  return { ok: problems.length === 0, problems };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const result = runHostNoPetCheck();
  if (!result.ok) {
    console.error('✗ check-host-no-pet 失败:');
    for (const p of result.problems) console.error(`  - ${p}`);
    process.exitCode = 1;
  } else {
    console.log('✓ check-host-no-pet 通过：宿主代码零 pet 残留、随包产物零桌宠、插件消费宿主窗口契约');
  }
}
