#!/usr/bin/env node
/**
 * 精简 JRE（jlink）JDK 模块覆盖门禁：
 *
 * 用 JDK 自带 `jdeps` 静态扫描后端业务代码（app.jar）与传递依赖（app/lib/*.jar），
 * 对照 `BACKEND_RUNTIME_MODULES` 实际裁出的模块闭集，在打包和 CI 阶段拦截
 * 任何会导致运行期 `NoClassDefFoundError` 的缺失 JDK 模块（例如 sshd-core 依赖的
 * `java.rmi`、MCP OAuth 回调依赖的 `jdk.httpserver`）。
 *
 * 两种用法：
 *   1. bundle 模式（用于 build-backend-runtime.mjs / release.yml）：
 *      node scripts/check-backend-modules.mjs --bundle=build/backend/win-x64
 *      node scripts/check-backend-modules.mjs --platform=win-x64
 *   2. jar 模式（用于 backend-ci.yml，无需跑 jlink，几秒内完成）：
 *      node scripts/check-backend-modules.mjs --jar=../target/dp-0.0.1-SNAPSHOT.jar
 */

import {spawnSync} from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {
  BACKEND_RUNTIME_MODULES,
  IGNORED_OPTIONAL_RUNTIME_MODULES,
  bundleDir as resolveBundleDir,
  resolvePlatformArg,
} from './backend-bundle.mjs';

const isWin = process.platform === 'win32';

function resolveJdkTool(toolName, jdkHome) {
  const home = jdkHome || process.env.JAVA_HOME;
  const binName = isWin ? `${toolName}.exe` : toolName;
  if (home) {
    const candidate = path.join(home, 'bin', binName);
    if (fs.existsSync(candidate)) return candidate;
  }
  return binName;
}

function execOrThrow(command, args, label) {
  const result = spawnSync(command, args, {
    encoding: 'utf8',
    maxBuffer: 32 * 1024 * 1024,
  });
  if (result.error) {
    throw new Error(`${label} 执行失败 (${command}): ${result.error.message}`);
  }
  if (result.status !== 0) {
    const detail = (result.stderr || result.stdout || '').trim();
    throw new Error(`${label} 失败（退出码 ${result.status}）:\n${detail}`);
  }
  return result.stdout;
}

function parseModuleList(stdout) {
  return new Set(
    stdout
      .split(/\r?\n/)
      .map(line => line.trim().split('@')[0])
      .filter(Boolean),
  );
}

function parseJdepsModuleDeps(stdout) {
  const text = stdout.trim();
  if (!text) return [];
  return text
    .split(',')
    .map(item => item.trim())
    .filter(Boolean);
}

/** 仅在校验失败时调用：定位每个缺失模块是由哪些 jar 引入的，方便排查。 */
function findModuleSources(jdepsBin, appJar, libGlob, targetModules) {
  const targetSet = new Set(targetModules);
  const byMod = new Map(targetModules.map(mod => [mod, new Set()]));
  const stdout = execOrThrow(
    jdepsBin,
    [
      '-summary',
      '--ignore-missing-deps',
      '--multi-release',
      '21',
      '--class-path',
      libGlob,
      '--recursive',
      appJar,
    ],
    'jdeps -summary',
  );
  for (const line of stdout.split(/\r?\n/)) {
    const match = line.trim().match(/^(\S+)\s+->\s+((?:java|jdk)\.[a-z0-9_.]+)$/);
    if (match && targetSet.has(match[2])) {
      byMod.get(match[2]).add(match[1]);
    }
  }
  return byMod;
}

/**
 * 校验后端产物所需的 JDK 模块是否全部被精简 JRE 覆盖。
 *
 * @param {{bundleDir?: string, jarPath?: string, jdkHome?: string}} options
 * @returns {{includedCount: number, directCount: number, transitiveCount: number}}
 */
export function checkBackendModules(options = {}) {
  const jdepsBin = resolveJdkTool('jdeps', options.jdkHome);
  const hostJavaBin = resolveJdkTool('java', options.jdkHome);

  let appDir;
  let appJar;
  let includedModules;
  let tempDir = null;

  try {
    if (options.bundleDir) {
      const stageDir = path.resolve(options.bundleDir);
      appDir = path.join(stageDir, 'app');
      appJar = path.join(appDir, 'app.jar');
      const runtimeJava = path.join(stageDir, 'runtime', 'bin', isWin ? 'java.exe' : 'java');
      if (!fs.existsSync(appJar)) {
        throw new Error(`缺少解包后的后端产物: ${appJar}`);
      }
      if (!fs.existsSync(runtimeJava)) {
        throw new Error(`缺少精简 JRE: ${runtimeJava}`);
      }
      includedModules = parseModuleList(execOrThrow(runtimeJava, ['--list-modules'], 'runtime --list-modules'));
    } else if (options.jarPath) {
      const fatJar = path.resolve(options.jarPath);
      if (!fs.existsSync(fatJar)) {
        throw new Error(`找不到后端 fat jar: ${fatJar}`);
      }
      tempDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-jdeps-gate-'));
      appDir = path.join(tempDir, 'app');
      execOrThrow(
        hostJavaBin,
        ['-Djarmode=tools', '-jar', fatJar, 'extract', '--destination', appDir, '--force'],
        'extract fat jar',
      );
      appJar = path.join(appDir, path.basename(fatJar));
      if (!fs.existsSync(appJar)) {
        throw new Error(`解包后未找到应用 jar: ${appJar}`);
      }
      // 用 JDK 原生 --limit-modules 计算 BACKEND_RUNTIME_MODULES 的精确传递闭集，与 jlink 同口径
      includedModules = parseModuleList(
        execOrThrow(
          hostJavaBin,
          ['--limit-modules', BACKEND_RUNTIME_MODULES.join(','), '--list-modules'],
          'java --limit-modules --list-modules',
        ),
      );
    } else {
      throw new Error('必须指定 bundleDir 或 jarPath');
    }

    const libGlob = path.join(appDir, 'lib', '*');

    // 1. 业务代码直接依赖：零豁免，必须 100% 在精简 JRE 模块闭集内
    const directModules = parseJdepsModuleDeps(
      execOrThrow(
        jdepsBin,
        ['--ignore-missing-deps', '--multi-release', '21', '--print-module-deps', appJar],
        'jdeps (app.jar)',
      ),
    );
    const missingDirect = directModules.filter(mod => !includedModules.has(mod));

    // 2. 全量传递依赖：必须在精简 JRE 闭集或显式豁免表内
    const transitiveModules = parseJdepsModuleDeps(
      execOrThrow(
        jdepsBin,
        [
          '--ignore-missing-deps',
          '--multi-release',
          '21',
          '--class-path',
          libGlob,
          '--recursive',
          '--print-module-deps',
          appJar,
        ],
        'jdeps (recursive)',
      ),
    );
    const ignoredSet = new Set(Object.keys(IGNORED_OPTIONAL_RUNTIME_MODULES));
    const missingTransitive = transitiveModules.filter(
      mod => !includedModules.has(mod) && !ignoredSet.has(mod),
    );

    if (missingDirect.length > 0 || missingTransitive.length > 0) {
      const allMissing = [...new Set([...missingDirect, ...missingTransitive])].sort();
      const sources = findModuleSources(jdepsBin, appJar, libGlob, allMissing);
      const lines = ['[backend-modules] 精简 JRE 模块门禁未通过！'];
      if (missingDirect.length > 0) {
        lines.push(`  业务代码 (app.jar) 直接依赖但缺失（不可豁免）: ${missingDirect.join(', ')}`);
      }
      if (missingTransitive.length > 0) {
        lines.push(`  传递依赖缺失且未在豁免表登记: ${missingTransitive.join(', ')}`);
      }
      for (const mod of allMissing) {
        const jars = [...(sources.get(mod) ?? [])].sort();
        lines.push(`    - ${mod}${jars.length ? `  ← ${jars.join(', ')}` : ''}`);
      }
      lines.push(
        '  处理方式：若运行期会走到该模块，请将其加入 frontend/scripts/backend-bundle.mjs 的 BACKEND_RUNTIME_MODULES；'
          + '若确认为三方库运行期不可达的可选/调试模块，请写明理由登记到 IGNORED_OPTIONAL_RUNTIME_MODULES。',
      );
      throw new Error(lines.join('\n'));
    }

    return {
      includedCount: includedModules.size,
      directCount: directModules.length,
      transitiveCount: transitiveModules.length,
    };
  } finally {
    if (tempDir) {
      fs.rmSync(tempDir, {recursive: true, force: true});
    }
  }
}

function findLatestFatJar(repoRoot) {
  const targetDir = path.join(repoRoot, 'target');
  if (!fs.existsSync(targetDir)) return null;
  const jars = fs
    .readdirSync(targetDir)
    .filter(name => name.endsWith('.jar') && !name.endsWith('.original') && !name.endsWith('-sources.jar'))
    .map(name => path.join(targetDir, name))
    .sort((a, b) => fs.statSync(b).mtimeMs - fs.statSync(a).mtimeMs);
  return jars[0] ?? null;
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const argv = process.argv.slice(2);
  const frontendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
  const repoRoot = path.resolve(frontendRoot, '..');
  const arg = name => argv.find(item => item.startsWith(`--${name}=`))?.slice(name.length + 3);

  const explicitBundle = arg('bundle');
  const explicitJar = arg('jar');
  const hasPlatform = argv.some(item => item.startsWith('--platform='));

  try {
    let summary;
    if (explicitBundle) {
      summary = checkBackendModules({bundleDir: path.resolve(explicitBundle)});
    } else if (hasPlatform) {
      const platform = resolvePlatformArg(argv);
      summary = checkBackendModules({bundleDir: resolveBundleDir(frontendRoot, platform)});
    } else if (explicitJar) {
      summary = checkBackendModules({jarPath: path.resolve(explicitJar)});
    } else {
      const detectedJar = findLatestFatJar(repoRoot);
      if (!detectedJar) {
        throw new Error('未传 --bundle / --jar，且 target/ 下找不到后端 fat jar');
      }
      summary = checkBackendModules({jarPath: detectedJar});
    }
    console.log(
      `[backend-modules] 通过（JRE 模块闭集 ${summary.includedCount} 个，覆盖业务直接依赖 ${summary.directCount} 个、传递依赖 ${summary.transitiveCount} 个）`,
    );
  } catch (error) {
    console.error(`\n${error instanceof Error ? error.message : String(error)}\n`);
    process.exit(1);
  }
}
