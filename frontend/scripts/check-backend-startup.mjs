import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import {execFile, spawn} from 'node:child_process';
import {generateKeyPairSync} from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {setTimeout as delay} from 'node:timers/promises';

const frontend = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const argument = (name, fallback) => process.argv.find(value => value.startsWith(`--${name}=`))?.slice(name.length + 3) ?? fallback;
const java = path.resolve(argument('java', path.join(frontend, 'build/backend/runtime/bin', process.platform === 'win32' ? 'javaw.exe' : 'java')));
const defaultExplodedJar = path.join(frontend, 'build/backend/app/app.jar');
const defaultJar = fs.existsSync(defaultExplodedJar) ? defaultExplodedJar : path.join(frontend, 'build/backend/app.jar');
const jar = path.resolve(argument('jar', defaultJar));
const appcdsPath = path.join(frontend, 'build/backend/app.jsa');
const state = path.resolve(argument('state', undefined) ?? fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-startup-')));
const timeout = Number(argument('timeout-ms', '90000'));
if (!Number.isFinite(timeout) || timeout <= 0) throw new Error('启动验证时限必须为正数');

for (const file of [java, jar]) {
  if (!fs.existsSync(file)) throw new Error(`缺少启动验证产物: ${file}`);
}
fs.mkdirSync(state, { recursive: true });
// 空配置无法拦住漏打新字段的旧后端；停用记录保留反序列化覆盖，又不会连接外部服务。
const mcpConfig = path.join(state, 'mcp.json');
if (!fs.existsSync(mcpConfig)) {
  fs.copyFileSync(path.join(frontend, '../src/test/resources/mcp-startup.json'), mcpConfig);
}
const listener = net.createServer();
await new Promise((resolve, reject) => { listener.once('error', reject); listener.listen(0, '127.0.0.1', resolve); });
const port = listener.address().port;
await new Promise(resolve => listener.close(resolve));

// 独立用户目录与配置，防止验证进程打开真实数据库或连接用户配置的 MCP。
const args = ['-Dfile.encoding=UTF-8', `-Duser.home=${state}`];
if (fs.existsSync(appcdsPath)) {
  args.push(`-XX:SharedArchiveFile=${appcdsPath}`);
}
args.push('-jar', jar, `--server.port=${port}`,
  '--logging.level.org.springframework.boot.availability.ApplicationAvailabilityBean=DEBUG',
  '--lingxi.skill.dir=', `--lingxi.data.dir=${path.join(state, 'data')}`,
  `--lingxi.sandbox.application-directory=${path.dirname(frontend)}`,
  `--lingxi.sandbox.state-directory=${path.join(state, 'sandbox')}`,
  `--lingxi.log.dir=${path.join(state, 'logs')}`);
for (const config of ['settings', 'mcp', 'model', 'provider', 'personalization', 'agent', 'workspace', 'team']) {
  args.push(`--lingxi.config.${config}.path=${path.join(state, `${config}.json`)}`);
}
args.push(`--lingxi.config.sandbox-security.directory=${path.join(state, 'security')}`);
const log = fs.createWriteStream(path.join(state, 'startup.log'));
const child = spawn(java, args, { cwd: state, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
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
  const codeFile = path.join(state, '.lingxi', 'remote', 'bootstrap-code');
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
  console.log(`打包后端启动通过: port=${port}, log=${path.join(state, 'startup.log')}`);
} catch (error) {
  console.error(tail);
  console.error(`启动日志: ${path.join(state, 'startup.log')}`);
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
