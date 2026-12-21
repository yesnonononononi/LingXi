/**
 * 宿主「零插件专属痕迹」门禁。
 *
 * <p>三条判据：
 * <ol>
 *   <li>宿主源码与配置（`src-tauri` / `src` / `scripts` / `tests` / 根配置 / CI 工作流）
 *       里不得出现这一族标识符：ASCII 词根与中文写法两族都判，见
 *       {@link RESIDUE_PATTERN} 与 {@link CN_RESIDUE_PATTERN}；</li>
 *   <li>随包分发目录与安装包落地产物里不得出现桌宠插件包；</li>
 *   <li>反向断言：桌宠插件必须消费宿主的 `ctx.window` 公开契约，不能自带一套窗口逻辑。</li>
 * </ol></p>
 *
 * <p><b>判据为什么不是 /pet/i</b>：桌宠在宿主里的命名几乎全是 `pet-poses`、`petDevServer`、
 * `getPetPrefs` 这类词根形式，而 `/pet/i` 只能抓独立的 `pet` 单词 —— 它漏掉全部词根形式，
 * 却会把 `ScopeTest`（`peT`）、`snippet`（`pet`）误判成命中。所以判据按「pet 作为词根」
 * 精确匹配，见 {@link RESIDUE_PATTERN}，误判与漏判两侧都有用例钉住。</p>
 *
 * <p>本文件与用例之所以叫 residue 而不是桌宠相关的名字：它们本身落在扫描范围内，
 * 文件名带被禁词根就得给自己开口子，那口子迟早被人借走。</p>
 */import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(HERE, '..');
const REPO_ROOT = path.resolve(FRONTEND_ROOT, '..');

/**
 * pet 作为标识符词根的匹配式。
 *
 * <p>两个分支缺一不可：① 词首形态（`pet` / `pet-poses` / `petDevServer` / `PET_ORPHAN` / `pet.html`）；
 * ② 驼峰内部形态（`getPetPrefs` 里 `Pet` 前一个字符是小写字母，① 匹配不到）。
 * 大小写敏感的枚举是关键：`ScopeTest` 的 `peT`、`petition` 的 `peti` 都不属于这几种写法。</p>
 */
export const RESIDUE_PATTERN = /(?:^|[^A-Za-z])(?:pet|Pet|PET)(?:$|[^A-Za-z]|[A-Z])|[a-z](?:Pet|PET)[A-Z]/;

/**
 * 中文写法的判据。
 *
 * <p>注释与文案里的「桌宠」同样是宿主开发过它的痕迹，而 ASCII 词根一个字都抓不到 ——
 * 实测漏掉 5 处宿主注释、2 处用例样本。所以这一条对**原始正文**判，不剥注释：
 * 中文在这个上下文里没有技术必需性，出现就说明是残留。</p>
 */
export const CN_RESIDUE_PATTERN = /桌宠/;

const SOURCE_EXTENSIONS = new Set([
  '.js', '.mjs', '.cjs', '.ts', '.mts', '.cts', '.vue', '.rs', '.json', '.yml', '.yaml', '.css', '.html',
]);

function stripComments(text, ext) {
  if (ext === '.yml' || ext === '.yaml') {
    return text.replace(/^\s*#.*$/gm, '');
  }
  if (ext === '.json') {
    return text;
  }
  return text
    .replace(/\/\*[\s\S]*?\*\//g, ' ')
    .replace(/(^|[^:])\/\/[^\n]*/g, '$1');
}

/** 仓库根的无扩展名配置文件（`.gitignore` / `.gitattributes`）用 `#` 注释。 */
function stripHashComments(text) {
  return text.replace(/^\s*#.*$/gm, '');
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

/**
 * 门禁自身与「跑插件的 CI 步骤」必须豁免：守卫的存在就意味它得写出被禁的名字。
 * 其余豁免一律不开口子 —— 有残留就修文件，不给白名单。
 */
const SELF_REL = 'frontend/scripts/check-host-residue.mjs';
const PLUGIN_CI_REL = '.github/workflows/plugin-ci.yml';

export function runResidueCheck(options = {}) {
  const frontendRoot = path.resolve(options.frontendRoot ?? FRONTEND_ROOT);
  const repoRoot = path.resolve(options.repoRoot ?? REPO_ROOT);
  const problems = [];

  const requiredDirs = [
    path.join(frontendRoot, 'src'),
    path.join(frontendRoot, 'scripts'),
    path.join(frontendRoot, 'tests'),
    path.join(frontendRoot, 'src-tauri', 'src'),
  ];
  for (const dir of requiredDirs) {
    if (!fs.existsSync(dir) || !fs.statSync(dir).isDirectory()) {
      problems.push(`门禁扫描目标目录缺失：${path.relative(repoRoot, dir).split(path.sep).join('/')}`);
    }
  }

  const rootConfigFiles = [
    path.join(repoRoot, '.gitignore'),
    path.join(repoRoot, '.gitattributes'),
  ].filter((file) => fs.existsSync(file));

  const frontendRootConfigs = fs
    .readdirSync(frontendRoot)
    .filter((name) => /^(?:vite|tsconfig).*\.(?:ts|json)$/.test(name))
    .map((name) => path.join(frontendRoot, name));

  const scanTargets = [
    ...collectFiles(path.join(frontendRoot, 'src-tauri', 'src')),
    ...collectFiles(path.join(frontendRoot, 'src-tauri', 'capabilities')),
    path.join(frontendRoot, 'src-tauri', 'tauri.conf.json'),
    ...collectFiles(path.join(frontendRoot, 'src')),
    ...collectFiles(path.join(frontendRoot, 'scripts')),
    ...collectFiles(path.join(frontendRoot, 'tests')),
    ...collectFiles(path.join(frontendRoot, 'public')),
    path.join(frontendRoot, 'package.json'),
    ...frontendRootConfigs,
    ...rootConfigFiles,
    ...collectFiles(path.join(repoRoot, '.github', 'workflows')).filter((file) => file.endsWith('.yml')),
  ];

  for (const file of scanTargets) {
    if (!fs.existsSync(file) || !fs.statSync(file).isFile()) continue;
    const rel = path.relative(repoRoot, file).split(path.sep).join('/');
    if (rel === SELF_REL || rel === PLUGIN_CI_REL) continue;
    const ext = path.extname(file).toLowerCase();
    const isHashCommentConfig = ext === '' && path.basename(file).startsWith('.');
    if (!isHashCommentConfig && !SOURCE_EXTENSIONS.has(ext)) continue;
    const raw = fs.readFileSync(file, 'utf8');
    const code = isHashCommentConfig ? stripHashComments(raw) : stripComments(raw, ext);
    if (RESIDUE_PATTERN.test(code) || CN_RESIDUE_PATTERN.test(raw)) {
      problems.push(`宿主文件仍含桌宠标识符：${rel}`);
    }
  }

  // 判据 2：随包目录与安装包落地目录
  const distCandidates = [
    path.join(repoRoot, 'plugins-dist', 'builtin'),
    ...collectFiles(path.join(frontendRoot, 'release')).filter((file) =>
      file.replace(/\\/g, '/').includes('/resources/plugins/')),
  ];
  for (const dir of distCandidates) {
    if (!fs.existsSync(dir)) continue;
    const entries = fs.statSync(dir).isDirectory() ? fs.readdirSync(dir) : [path.basename(dir)];
    for (const entry of entries) {
      if (/desktop-pet/i.test(entry)) problems.push(`随包产物出现了桌宠插件：${dir} / ${entry}`);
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
      problems.push('反向断言失败：bridge.ts 未消费宿主 ctx.window / PluginWindowContext 契约');
    }
    if (!windowCode.includes('activateWindow')) {
      problems.push('反向断言失败：window.ts 未导出 activateWindow');
    }
  }

  return { ok: problems.length === 0, problems };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const result = runResidueCheck();
  if (!result.ok) {
    console.error('✗ check-host-residue 失败:');
    for (const problem of result.problems) console.error(`  - ${problem}`);
    process.exitCode = 1;
  } else {
    console.log('✓ check-host-residue 通过：宿主零桌宠痕迹、随包产物零桌宠、插件消费宿主窗口契约');
  }
}
