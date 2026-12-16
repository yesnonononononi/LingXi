'use strict';

/**
 * 后端（Spring Boot fat jar）的启动 / 就绪等待 / 关闭。
 *
 * 三条硬约束（都是 Windows 桌面端踩过的坑）：
 * 1. 必须用 javaw.exe 启动 —— 它是 GUI 子系统程序，不挂控制台，天然没有黑窗口；
 *    用 java.exe 就得靠 windowsHide 兜，一旦哪天 stdio 改成 inherit 黑窗口立刻回来。
 * 2. 「进程活着」不等于「服务可用」：JVM 起来到 Tomcat 监听端口之间有好几秒，端口能连也不等于可用 ——
 *    建库迁移、状态目录与接入码都在 ApplicationRunner 里，晚于端口监听。就绪只能靠轮询后端自己报的
 *    /startup/ready（503 = 启动期还没走完），不能靠 sleep 拍脑袋。
 * 3. Windows 上父进程退出不会带走子进程，必须显式杀，否则每次退出都残留一个孤儿 JVM 占着 8088。
 */

const { spawn, execFile } = require('child_process');
const fs = require('fs');
const net = require('net');
const path = require('path');

/** 安装版端口。 */
const BACKEND_PORT = 8088;
/** 开发版端口：Vite 代理目标与凭证 origin 都指向它，与安装版隔离。 */
const DEV_BACKEND_PORT = 8089;

/**
 * 后端 origin —— 凭证与「当前后端」判定的真实身份。
 *
 * <p>开发态渲染层的请求走 Vite 代理（请求基址是空串），而凭证按后端 origin 记录，
 * 因此「凭证按哪个 origin 记账」必须由这里单点给出，不能让渲染层拿请求基址去猜。</p>
 *
 * @param {boolean} isPackaged 是否安装版
 */
function backendOrigin(isPackaged) {
  return `http://localhost:${isPackaged ? BACKEND_PORT : DEV_BACKEND_PORT}`;
}
/** 冷启动 = JVM + Spring 上下文 + 数据库连接池，给足 90s */
const READY_TIMEOUT_MS = 90000;
const READY_POLL_MS = 300;

let child = null;
let logStream = null;
let logFn = () => {};
/** 是否由本进程启动 —— 复用别人起的后端时退出不能去杀它 */
let ownsProcess = false;
let stopping = false;
/** 就绪后才置位：启动期的进程退出由就绪循环报错，不能再走 onCrash 弹第二次窗 */
let started = false;

/**
 * 解析产物位置。
 * 打包态：jar 与 JRE 都随 extraResources 落到 resources/backend 下；
 * 开发态：JRE 取 frontend/build/backend/，jar 取仓库根 target/。
 *
 * @param frontendRoot frontend 目录绝对路径（即 electron/ 的上一级）
 */
function resolveLayout(frontendRoot, isPackaged, resourcesPath) {
  const runtimeDir = isPackaged
    ? path.join(resourcesPath, 'backend', 'runtime')
    : path.join(frontendRoot, 'build', 'backend', 'runtime');
  return {
    runtimeDir,
    jar: isPackaged
      ? path.join(resourcesPath, 'backend', 'app.jar')
      : path.resolve(frontendRoot, '..', 'target', 'dp-0.0.1-SNAPSHOT.jar'),
    // 类 Unix 没有 javaw，只有 java；那边本来也不会弹控制台
    javaExe: path.join(runtimeDir, 'bin', process.platform === 'win32' ? 'javaw.exe' : 'java'),
  };
}

/** 探测端口是否已被监听（连上即视为有服务） */
function isPortOpen(port, timeoutMs = 800) {
  return new Promise((resolve) => {
    const socket = net.connect({ host: '127.0.0.1', port });
    const finish = (open) => {
      socket.destroy();
      resolve(open);
    };
    socket.setTimeout(timeoutMs);
    socket.once('connect', () => finish(true));
    socket.once('timeout', () => finish(false));
    socket.once('error', () => finish(false));
  });
}

/**
 * 后端是否已完成启动期准备。
 *
 * <p>端口能连只证明 Tomcat 在监听。建库迁移、签署密钥与接入码都在 ApplicationRunner 里，
 * 而它晚于端口监听执行 —— 这段窗口里客户端发起的接入会拿到「接入码无效」或建表异常，
 * 与真实原因无关。因此以 /startup/ready 返回 200 为准（503 = 还在启动）。</p>
 *
 * @param {number} port 后端端口
 * @param {number} [timeoutMs] 单次探测超时
 * @returns {Promise<boolean>} 已就绪为 true
 */
async function isBackendReady(port, timeoutMs = 1500) {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/startup/ready`, {
      signal: AbortSignal.timeout(timeoutMs),
    });
    return response.ok;
  } catch {
    return false;
  }
}

/** 复用端口时等待正在初始化的 LingXi 后端走完启动期（只对 503 等待，避免阻塞非本应用或旧版接口）。 */
async function waitUntilReusedReady(port) {
  const deadline = Date.now() + READY_TIMEOUT_MS;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/startup/ready`, {
        signal: AbortSignal.timeout(1500),
      });
      if (response.status !== 503) {
        return;
      }
    } catch {
      return;
    }
    await sleep(READY_POLL_MS);
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** 目录能建且能写才算数：装到 Program Files 时 mkdir 就可能失败。 */
function ensureWritableDirectory(directory) {
  try {
    fs.mkdirSync(directory, { recursive: true });
    fs.accessSync(directory, fs.constants.W_OK);
    return true;
  } catch {
    return false;
  }
}

function resolveLogDirectory(preferred, fallback) {
  if (ensureWritableDirectory(preferred)) return preferred;
  ensureWritableDirectory(fallback);
  return fallback;
}

function execFileAsync(file, args) {
  return new Promise((resolve) => {
    execFile(file, args, { windowsHide: true }, () => resolve());
  });
}

/**
 * 启动后端。
 *
 * @returns {Promise<{port:number, reused:boolean, skipped?:boolean}>}
 *   reused=true 表示 8088 上本来就有服务（IDE 里跑的后端，或上次残留），直接复用；
 *   skipped=true 表示开发态缺产物、按约定跳过（由开发者自己起后端）。
 */
async function start({ frontendRoot, isPackaged, executablePath, resourcesPath, userDataDir, logPath, isDev, onCrash }) {
  logFn = (msg) => {
    const line = `[${new Date().toISOString()}] ${msg}`;
    console.log(`[Backend] ${msg}`);
    if (logStream) logStream.write(`${line}\n`);
  };

  const layout = resolveLayout(frontendRoot, isPackaged, resourcesPath);
  const backendPort = isPackaged ? BACKEND_PORT : DEV_BACKEND_PORT;
  // 安装位置来自 Electron，不能用 JVM 的可写工作目录反推；开发态使用项目根目录。
  const applicationDirectory = process.env.LINGXI_SANDBOX_APPLICATION_DIRECTORY
    || (isPackaged ? path.dirname(executablePath) : path.resolve(frontendRoot, '..'));
  // 日志目录固定为「应用安装目录/logs」，界面据此拼路径去开文件预览。
  // 装到 Program Files 之类不可写的位置时回落 userData —— 否则 logback 的文件 appender 起不来，
  // 「点击查看日志」会指向一个永远不存在的文件。回落结果同样回传给渲染层，两边始终看同一个目录。
  const logDir = resolveLogDirectory(path.resolve(applicationDirectory, 'logs'), path.join(userDataDir, 'logs'));

  // 端口已占用：可能是用户在 IDE 里跑着后端，也可能是上次崩溃残留的孤儿 JVM。
  // 两种都直接复用 —— 既不会「端口占用」启动失败，也不会去杀不属于自己的进程。
  if (await isPortOpen(backendPort)) {
    await waitUntilReusedReady(backendPort);
    logFn(`端口 ${backendPort} 已有服务，直接复用（退出时不会结束它）`);
    return { port: backendPort, reused: true };
  }

  // 源码目录里的旧 jar 可能没有隔离配置，只允许连接 IDE 启动的开发后端。
  if (!isPackaged) {
    logFn(`开发态等待 IDE 后端: port=${backendPort}`);
    return { port: backendPort, reused: false, skipped: true };
  }

  const missing = [];
  if (!fs.existsSync(layout.jar)) missing.push(`后端 jar: ${layout.jar}`);
  if (!fs.existsSync(layout.javaExe)) missing.push(`内置 JRE: ${layout.javaExe}`);
  if (missing.length > 0) {
    const detail = `缺少后端运行产物：\n  - ${missing.join('\n  - ')}\n请先执行 npm run backend:runtime 生成。`;
    // 开发态由开发者自己起后端（IDE），不该因为没打产物就挡住前端调试
    if (isDev) {
      logFn(`开发态跳过启动后端：${missing.join('; ')}`);
      return { port: backendPort, reused: false, skipped: true };
    }
    throw new Error(detail);
  }

  fs.mkdirSync(path.dirname(logPath), { recursive: true });
  // 数据目录由后端按配置项 lingxi.data.dir 自行创建（缺省 ~/.lingxi/data，
  // 里面是 SQLite 库文件 lingxi.sqlite 与 checkpoints 检查点正文目录），
  // Electron 不插手数据目录，这里只负责日志文件。
  logStream = fs.createWriteStream(logPath, { flags: 'a' });

  const args = [
    '-Dfile.encoding=UTF-8',
    '-Duser.language=zh',
    '-Duser.country=CN',
    // 堆参数按实测定，不是拍脑袋：运行中的实例 
    // 显式 GC 后存活集只有 141.8 MB（app.jar 本身 1020 个类 + o200k 词表 + H2 页缓存）。
    // 历史上 1 GiB 是为了绕开「Execution 正文整段存 H2」造成的 OOM，
    // 改成文件检查点后那个峰值已经不存在，继续按 1 GiB 留额等于白占内存。
    '-Xms64m',
    '-Xmx512m',
    // 实测常驻 127 个线程（Tomcat/MyBatis 解析池/ForkJoin/GC），默认 1 MB 栈白白保留 127 MB，
    // 业务链路没有深递归，512 KB 足够。
    '-Xss512k',
    // Metaspace 实测 118 MB committed，不设上限时 reserved 会标到 1 GiB。
    '-XX:MaxMetaspaceSize=192m',
    // code cache 默认 ReservedCodeCacheSize=240 MB（分段后 122+122+7.6），对本应用过大。
    '-XX:ReservedCodeCacheSize=96m',
    // G1 默认只在新对象分配有压力时才回收，实测跑几小时后堆 used 438 MB、committed 567 MB，
    // 而真实存活只 142 MB——剩下 296 MB 是挂着不还的垃圾。
    // 下面三个参数让它空闲时主动 GC 并把空闲区还给操作系统。
    '-XX:G1PeriodicGCInterval=30000',
    '-XX:MinHeapFreeRatio=10',
    '-XX:MaxHeapFreeRatio=40',
    '-jar',
    layout.jar,
    `--server.port=${backendPort}`,
    `--lingxi.sandbox.application-directory=${applicationDirectory}`,
    `--lingxi.sandbox.state-directory=${process.env.LINGXI_SANDBOX_STATE_DIRECTORY || path.join(userDataDir, 'sandbox')}`,
    `--lingxi.log.dir=${process.env.LINGXI_LOG_DIR || logDir}`,
  ];
  // 数据库内置（SQLite 文件库 + sqlite-jdbc 自带各平台 JNI 原生库，用户机器不需要装任何数据库）。
  // 发版档与基础档同源（连接串由后端按数据目录组装，不再有 application-prod.yaml）；
  // 传 LX_SPRING_PROFILE 环境变量可覆盖为其他档位，例如dev 的 H2 混合模式。
  args.push(`--spring.profiles.active=${process.env.LX_SPRING_PROFILE || 'prod'}`);

  logFn(`启动后端: ${layout.javaExe} ${args.join(' ')}`);
  logFn(`WARN/ERROR 日志目录: ${process.env.LINGXI_LOG_DIR || logDir}`);
  child = spawn(layout.javaExe, args, {
    // cwd 必须是可写目录：装到 Program Files 后 jar 旁边不可写，
    // 而 JVM 崩溃转储、相对路径配置等都会落在 cwd。不设 cwd 会继承安装目录 → 静默写失败。
    cwd: userDataDir,
    windowsHide: true,
    stdio: ['ignore', 'pipe', 'pipe'],
    // 不再改写 JAVA_HOME：启动用的是绝对路径 layout.javaExe，JAVA_HOME 对启动没有任何作用，
    // 但它是进程级环境变量，会原样继承给用户在本应用里跑的所有子进程（例如 mvn 构建）。
    // 而 runtimeDir 是 jlink 裁剪过的 JRE，不含 javac，覆盖过去会让子进程报 No such compiler 'javac'。
    env: { ...process.env },
  });
  ownsProcess = true;

  // javaw 没有控制台，不重定向日志就彻底什么都看不到；出问题只能靠这个文件
  child.stdout.pipe(logStream, { end: false });
  child.stderr.pipe(logStream, { end: false });
  child.on('error', (err) => logFn(`后端进程启动失败: ${err.message}`));
  child.on('exit', (code, signal) => {
    // 启动期的退出由下面的就绪循环负责报错，这里再弹一次就成双弹窗了
    if (stopping || !started) return;
    logFn(`后端进程意外退出: code=${code} signal=${signal}`);
    onCrash?.(code, signal);
  });

  const deadline = Date.now() + READY_TIMEOUT_MS;
  let lastLoggedSecond = -1;
  let ready = false;
  while (Date.now() < deadline) {
    if (await isBackendReady(backendPort)) {
      ready = true;
      break;
    }
    // 进程都死了就别再等到超时，早点把日志路径给用户
    if (child && child.exitCode !== null) break;
    const elapsedSecond = Math.floor((Date.now() - (deadline - READY_TIMEOUT_MS)) / 1000);
    if (elapsedSecond >= 5 && elapsedSecond % 5 === 0 && elapsedSecond !== lastLoggedSecond) {
      lastLoggedSecond = elapsedSecond;
      logFn(`等待后端就绪… ${elapsedSecond}s`);
    }
    await sleep(READY_POLL_MS);
  }

  if (!ready) {
    throw new Error(
      `后端在 ${READY_TIMEOUT_MS / 1000}s 内未就绪（端口 ${backendPort} 未报告就绪）。\n后端日志: ${logPath}`
    );
  }

  logFn(`后端就绪: http://127.0.0.1:${backendPort}`);
  started = true;
  return { port: backendPort, reused: false };
}

/** 关闭后端；只杀自己启动的那个进程树 */
async function stop() {
  if (!child || !ownsProcess || stopping) {
    logStream?.end();
    return;
  }
  stopping = true;
  const pid = child.pid;
  if (process.platform === 'win32') {
    // /T 连子进程树一起收，/F 强制 —— Windows 没有 SIGTERM 语义，JVM 收不到优雅关闭信号
    await execFileAsync('taskkill', ['/pid', String(pid), '/T', '/F']);
  } else {
    child.kill('SIGTERM');
  }
  logFn(`后端已关闭: pid=${pid}`);
  logStream?.end();
  logStream = null;
  child = null;
  ownsProcess = false;
}

module.exports = { start, stop, BACKEND_PORT, DEV_BACKEND_PORT, backendOrigin };
