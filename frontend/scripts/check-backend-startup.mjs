import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import {execFile, spawn} from 'node:child_process';
import {generateKeyPairSync} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {setTimeout as delay} from 'node:timers/promises';
import {DEFAULT_JVM_ARGS, bundleDir, readManifest, resolvePlatformArg} from './backend-bundle.mjs';

/**
 * 启动自检：用随包精简 JRE 真正起一次后端，验证 /startup/ready 与鉴权链路在打包产物里成立。
 *
 * 启动参数取自 bundle 的 manifest.json（jvmArgs），状态目录只传一个 --lingxi.home=<临时目录>：
 * 与桌面宿主、远端 SSH 启动器读的是同一份契约，不再手拼一长串路径参数。
 */

const frontend = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const argument = (name, fallback) => process.argv.find(value => value.startsWith(`--${name}=`))?.slice(name.length + 3) ?? fallback;
const platform = resolvePlatformArg(process.argv.slice(2));
const bundle = path.resolve(argument('bundle', bundleDir(frontend, platform)));
const manifest = readManifest(bundle);
const jvmArgs = manifest?.jvmArgs ?? DEFAULT_JVM_ARGS;
const java = path.resolve(argument('java', path.join(bundle, 'runtime/bin', process.platform === 'win32' ? 'javaw.exe' : 'java')));
// 相对路径 + cwd=bundle：AppCDS 归档里记录的 classpath 才是跟着目录搬家的那一份
const jarArgument = argument('jar', 'app/app.jar');
const jar = path.resolve(bundle, jarArgument);
const appcdsPath = path.join(bundle, 'app.jsa');
const state = path.resolve(argument('state', undefined) ?? fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-startup-')));
const timeout = Number(argument('timeout-ms', '90000'));
if (!Number.isFinite(timeout) || timeout <= 0) throw new Error('启动验证时限必须为正数');

for (const file of [java, jar]) {
  if (!fs.existsSync(file)) throw new Error(`缺少启动验证产物: ${file}`);
}
if (manifest && manifest.platform !== platform) {
  throw new Error(`bundle 的 manifest 平台 (${manifest.platform}) 与 --platform=${platform} 不一致: ${bundle}`);
}
fs.mkdirSync(state, { recursive: true });
// 空配置无法拦住漏打新字段的旧后端；停用记录保留反序列化覆盖，又不会连接外部服务。
const mcpConfig = path.join(state, 'config', 'mcp.json');
if (!fs.existsSync(mcpConfig)) {
  fs.mkdirSync(path.dirname(mcpConfig), { recursive: true });
  fs.copyFileSync(path.join(frontend, '../src/test/resources/mcp-startup.json'), mcpConfig);
}
const listener = net.createServer();
await new Promise((resolve, reject) => { listener.once('error', reject); listener.listen(0, '127.0.0.1', resolve); });
const port = listener.address().port;
await new Promise(resolve => listener.close(resolve));

// 独立 lingxi.home：数据、配置、接入层密钥与日志全部落到临时目录，绝不碰真实数据库或用户配置。
const args = [...jvmArgs, `-Duser.home=${state}`];
if (fs.existsSync(appcdsPath)) {
  args.push(`-XX:SharedArchiveFile=${appcdsPath}`);
}
args.push('-jar', jarArgument, `--server.port=${port}`,
  '--logging.level.org.springframework.boot.availability.ApplicationAvailabilityBean=DEBUG',
  `--lingxi.home=${state}`,
  `--lingxi.sandbox.application-directory=${path.dirname(frontend)}`);
const logFile = path.join(state, 'startup.log');
const log = fs.createWriteStream(logFile);
const child = spawn(java, args, { cwd: bundle, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
let tail = '';
let exited = false;
let failure;
const closed = new Promise(resolve => child.once('close', resolve));
for (const stream of [child.stdout, child.stderr]) {
  stream.pipe(log, { end: false });
  stream.on('data', chunk => { tail = (tail + chunk.toString('utf8')).slice(-24000); });
}
child.once('error', error => { failure = error; });
child.once('exit', (code, signal) => {
  exited = true;
  failure = new Error(`后端验证进程已退出: code=${code}, signal=${signal}`);
});

/**
 * 用自持 Ed25519 密钥 + 一次性接入码登记本设备，换一张访问令牌。
 *
 * <p>鉴权改造后不再下发 desktop-token：服务器只存公钥，客户端每次自己生成身份。
 * 接入码还没落盘时返回空串，由外层重试。</p>
 */
async function pairDevice(port, state) {
  const codeFile = path.join(state, 'remote', 'bootstrap-code');
  if (!fs.existsSync(codeFile)) return '';
  const code = fs.readFileSync(codeFile, 'utf8').trim();
  if (!code) return '';
  const publicKey = generateKeyPairSync('ed25519').publicKey
      .export({type: 'spki', format: 'der'}).toString('base64');
  const response = await fetch(`http://127.0.0.1:${port}/remote/bootstrap`, {
    method: 'POST',
    headers: {'content-type': 'application/json'},
    body: JSON.stringify({code, deviceName: 'startup-check', kind: 'DESKTOP', publicKey}),
    signal: AbortSignal.timeout(2000),
  });
  const body = await response.json();
  return response.ok && body.code === 1 ? (body.data?.token ?? '') : '';
}

try {
  const deadline = Date.now() + timeout;
  let ready = false;
  let token = '';
  while (Date.now() < deadline) {
    if (failure) throw failure;
    // 端口与 Started 日志可能先于启动任务完成，必须等 Spring 就绪并验证真实业务接口。
    if (/ReadinessState.*ACCEPTING_TRAFFIC/.test(tail)) {
      try {
        // 业务接口一律要凭证；本机回环也不再豁免。带上真令牌请求，顺带验证
        // 「接入码发布 + 设备登记 + 令牌签发 + 鉴权解析」在打包产物里同样成立。
        if (!token) token = await pairDevice(port, state);
        const response = await fetch(`http://127.0.0.1:${port}/config/current`,
            {headers: token ? {authorization: `Bearer ${token}`} : {}, signal: AbortSignal.timeout(2000)});
        const body = await response.json();
        if (response.ok && body.code === 1 && Object.hasOwn(body, 'data')) { ready = true; break; }
      } catch { /* 等待业务接口就绪。 */ }
    }
    await delay(200);
  }
  if (!ready) throw new Error(`后端启动验证超时: timeout=${timeout}ms`);
  // 归档带着另一个目录训出来的 classpath 时 JVM 只会打一行提示然后静默弃用；
  // 这里把它当失败，否则「CDS 其实没生效」会被当成一切正常。
  if (fs.existsSync(appcdsPath)) {
    const cdsFailure = fs.readFileSync(logFile, 'utf8').split(/\r?\n/)
      .find(line => /(CDS|shared archive|SharedArchiveFile)/i.test(line)
        && /(warning|error|unable|cannot|mismatch|incompatible|different)/i.test(line));
    if (cdsFailure) throw new Error(`AppCDS 归档与运行环境不匹配: ${cdsFailure.trim()}`);
  }
  console.log(`打包后端启动通过: platform=${platform}, port=${port}, log=${logFile}`);
} catch (error) {
  console.error(tail);
  console.error(`启动日志: ${logFile}`);
  process.exitCode = 1;
  console.error(error.message);
} finally {
  if (!exited && child.pid) {
    if (process.platform === 'win32') {
      await new Promise(resolve => execFile('taskkill', ['/pid', String(child.pid), '/T', '/F'], { windowsHide: true }, resolve));
    } else child.kill('SIGTERM');
    await closed;
  }
  log.end();
}
