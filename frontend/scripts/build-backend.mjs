import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {resolveMaven, runMaven} from './maven-runtime.mjs';
import {prepareFrameworks} from './framework-deps.mjs';

export function buildBackend(repoRoot, goal = 'package', options = {}) {
  if (!['compile', 'test', 'verify', 'package'].includes(goal)) throw new Error('后端构建只支持 compile、test、verify、package');
  const maven = options.maven ?? resolveMaven(repoRoot);
  const repository = (options.prepare ?? prepareFrameworks)(repoRoot, maven, options);
  // 产品版本号以 frontend/package.json 为单一真源：写进 jar 清单，后端在 /remote/identity 里自报 appVersion
  const version = options.version ?? readProductVersion(repoRoot);
  (options.runMaven ?? runMaven)(maven, ['-B', '-ntp', ...(options.offline ? ['-o'] : []), `-Dmaven.repo.local=${repository}`, `-Dlingxi.app.version=${version}`, ...(goal === 'package' ? ['-DskipTests'] : []), goal], repoRoot);
  return repository;
}

function readProductVersion(repoRoot) {
  const pkgPath = path.join(repoRoot, 'frontend', 'package.json');
  if (!fs.existsSync(pkgPath)) return '0.0.0-dev';
  return JSON.parse(fs.readFileSync(pkgPath, 'utf8')).version ?? '0.0.0-dev';
}

const scriptPath = fileURLToPath(import.meta.url);
if (process.argv[1] && path.resolve(process.argv[1]) === scriptPath) {
  try {
    const goal = process.argv.slice(2).find(argument => !argument.startsWith('--')) ?? 'verify';
    buildBackend(path.resolve(path.dirname(scriptPath), '../..'), goal, { offline: process.argv.includes('--offline') });
  } catch (error) {
    console.error(`后端构建失败: ${error.message}`);
    process.exitCode = 1;
  }
}
