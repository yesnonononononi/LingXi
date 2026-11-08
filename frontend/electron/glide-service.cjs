/**
 * Glide 服务编排（主进程侧）：端口挑选 / 启动 / 就绪判定 / 停服回收 / 状态上报。
 *
 * <p>这个模块只做「进程与文件」的事，不做 IPC 与来源校验（那是 `main.cjs` 与
 * `project-page-preview.cjs` 的职责），也**不**决定工作区是谁——工作区必须由调用方
 * 从后端 `/workspace/find/{id}` 的 `hostDir` 解析后传进来（沿用 `file-preview.cjs:34`
 * 的回环口径），本模块再用 `realpath` 复核一次，双保险。</p>
 *
 * <p>三条来自设计的硬约束：</p>
 * <ol>
 *   <li><b>就绪必须两条都成立</b>：日志出现 `listening on ws://localhost:<port>` **且**
 *       `GET /` 返回 200。只信日志会在服务还没接完监听器时误判就绪。</li>
 *   <li><b>不依赖用户装 Node</b>：默认用 `process.execPath` + `ELECTRON_RUN_AS_NODE=1`
 *       跑上游 ESM CLI；本机 Electron 跑不通时才退回系统 `node`，并把用了哪个
 *       <b>如实记录下来</b>（`runtimeSource`），两者都不可用时明确给出
 *       `RUNTIME_MISSING` 降级：编辑通道不可用、浏览通道保留，绝不静默。</li>
 *   <li><b>停止要先排空</b>：先等在途写事务安静下来（≤5s），再杀进程树；超时就如实标
 *       「写入未确认」，同时清理自己建的 `glide-components.json` 与 `.glide-*.tmp` 检查结果。</li>
 * </ol>
 */

const {spawn} = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const net = require('node:net');
const path = require('node:path');
// 回环地址校验复用阶段一的同一份实现：两处各写一份必然漂移。
const {resolveLocalBase} = require('./file-preview.cjs');

/** 上游包名（精确版本由 `vendor/glide/package.json` 钉死）。 */
const PACKAGE_NAME = '@srivarsank/glide';
/** CLI 相对包根的路径。 */
const CLI_RELATIVE_PATH = path.join('dist', 'cli.js');
/** 编辑器端口挑选区间（含两端）。 */
const EDITOR_PORT_MIN = 7800;
const EDITOR_PORT_MAX = 7899;
/** targetPort 合法区间（用户 dev server 的端口）。 */
const TARGET_PORT_MIN = 1024;
const TARGET_PORT_MAX = 65535;
/** 就绪等待总时长：首次冷启动要读注册表 + server 起来，给足 60s。 */
const READY_TIMEOUT_MS = 60000;
/** 就绪轮询间隔。 */
const READY_POLL_MS = 250;
/**
 * 起不来就换下一个运行时的错误码。
 *
 * <p>只有「这个运行时根本跑不起上游 CLI」才允许回落：进程 spawn 失败、启动即退出、
 * 到点还没 listening。业务失败（端口被占、工作区没权限）不在此列 —— 换运行时也救不了，
 * 直接把它当结论报给界面。</p>
 */
const RUNTIME_FALLBACK_CODES = Object.freeze(['SPAWN_FAILED', 'READY_TIMEOUT']);
/** 停在途事务的最长等待。 */
const DRAIN_TIMEOUT_MS = 5000;
/** 「安静」判据：这么长时间元数据文件没有变化就认为队列已排空。 */
const DRAIN_QUIET_MS = 500;
/** 环形日志保留行数。 */
const RING_LOG_LIMIT = 200;
/** 上游固定在项目根写的注册表文件（F3）。 */
const METADATA_FILE = 'glide-components.json';
/** 上游写盘的临时文件名形态（F12）。 */
const TEMP_FILE_PATTERN = /^\.glide-[A-Za-z0-9-]+\.tmp$/;
/** 就绪日志行：`... listening on ws://localhost:7811`（也接受 127.0.0.1）。 */
const READY_LINE_PATTERN = /listening on ws:\/\/(?:localhost|127\.0\.0\.1)(?::(\d+))?/i;

/** 本机回环主机名白名单（与 `file-preview.cjs` 的 `resolveLocalBase` 同一口径）。 */
const ALLOWED_HOSTNAMES = Object.freeze(['localhost', '127.0.0.1', '[::1]']);

/** 服务状态枚举（与渲染层 `GlideServiceState` 一一对应）。 */
const SERVICE_STATES = Object.freeze({
  idle: 'idle',
  starting: 'starting',
  ready: 'ready',
  failed: 'failed',
  stopping: 'stopping',
});

/** 错误码枚举（与设计 §3.1 的 `GlideErrorCode` 一一对应）。 */
const ERROR_CODES = Object.freeze({
  BAD_REQUEST: 'BAD_REQUEST',
  WORKSPACE_UNAVAILABLE: 'WORKSPACE_UNAVAILABLE',
  PORT_EXHAUSTED: 'PORT_EXHAUSTED',
  RUNTIME_MISSING: 'RUNTIME_MISSING',
  SPAWN_FAILED: 'SPAWN_FAILED',
  READY_TIMEOUT: 'READY_TIMEOUT',
  ALREADY_RUNNING_OTHER_WORKSPACE: 'ALREADY_RUNNING_OTHER_WORKSPACE',
});

/**
 * 构造带错误码的异常（IPC 层按 `error.code` 映射到 `GlideErrorCode`）。
 *
 * @param {string} code 错误码。
 * @param {string} message 面向用户的中文说明。
 * @returns {Error} 带 `code` 属性的 Error。
 */
function glideError(code, message) {
  const error = new Error(message);
  error.code = code;
  return error;
}

/**
 * 解析 Glide 运行时布局（开发态两处回退、打包态走 resources）。
 *
 * <p>开发态顺序：`frontend/build/glide/...`（`npm run glide:runtime` 的产物）→
 * `frontend/vendor/glide/...`（直接装了 vendor 依赖的情况）。打包态只有一处：
 * `resourcesPath/glide/node_modules/@srivarsank/glide/dist/cli.js`（extraResources 的落地位置）。</p>
 *
 * @param {string} frontendRoot frontend 目录绝对路径（`electron/` 的上一级）。
 * @param {boolean} isPackaged 是否安装版。
 * @param {string} resourcesPath `process.resourcesPath`。
 * @returns {{cliPath: string, packageRoot: string, version: string, packaged: boolean, exists: boolean, source: string}}
 *   运行时布局；`exists` 为 false 时调用方必须走 `RUNTIME_MISSING` 降级。
 */
function resolveGlideLayout(frontendRoot, isPackaged, resourcesPath) {
  const candidates = [];
  if (isPackaged) {
    candidates.push({packageRoot: path.join(resourcesPath, 'glide', 'node_modules', PACKAGE_NAME), source: 'packaged'});
  } else {
    candidates.push({packageRoot: path.join(frontendRoot, 'build', 'glide', 'node_modules', PACKAGE_NAME), source: 'build'});
    candidates.push({packageRoot: path.join(frontendRoot, 'vendor', 'glide', 'node_modules', PACKAGE_NAME), source: 'vendor'});
  }
  for (const candidate of candidates) {
    const cliPath = path.join(candidate.packageRoot, CLI_RELATIVE_PATH);
    if (fs.existsSync(cliPath)) {
      let version = '';
      try {
        const manifest = JSON.parse(fs.readFileSync(path.join(candidate.packageRoot, 'package.json'), 'utf8'));
        version = typeof manifest.version === 'string' ? manifest.version : '';
      } catch {
        version = '';
      }
      return {cliPath, packageRoot: candidate.packageRoot, version, packaged: Boolean(isPackaged), exists: true, source: candidate.source};
    }
  }
  const fallbackRoot = candidates.length > 0 ? candidates[0].packageRoot : path.join(frontendRoot, 'build', 'glide');
  return {
    cliPath: path.join(fallbackRoot, CLI_RELATIVE_PATH),
    packageRoot: fallbackRoot,
    version: '',
    packaged: Boolean(isPackaged),
    exists: false,
    source: candidates.length > 0 ? candidates[0].source : 'missing',
  };
}

/**
 * 校验 targetPort 区间（编辑器代理会直接打到这个端口，传错了页面就是空白）。
 *
 * @param {unknown} value 渲染层提交的端口。
 * @returns {number} 合法端口号。
 * @throws {Error} 非整数或超出 1024–65535。
 */
function normalizeTargetPort(value) {
  const port = typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : value;
  if (typeof port !== 'number' || !Number.isSafeInteger(port) || port < TARGET_PORT_MIN || port > TARGET_PORT_MAX) {
    throw glideError(ERROR_CODES.BAD_REQUEST, `目标端口必须是 ${TARGET_PORT_MIN}–${TARGET_PORT_MAX} 之间的整数`);
  }
  return port;
}

/**
 * 从用户填的页面地址里取出端口（Glide 只认端口，端口错了代理就打到别处）。
 *
 * @param {string} address 用户地址（`http://localhost:5199/`）。
 * @returns {number} 端口号。
 * @throws {Error} 地址不是 http/https 回环地址，或没有显式端口。
 */
function resolveTargetPortFromAddress(address) {
  if (typeof address !== 'string' || !address.trim()) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '页面地址不能为空');
  }
  let url;
  try {
    url = new URL(address.trim());
  } catch {
    throw glideError(ERROR_CODES.BAD_REQUEST, '页面地址格式不正确');
  }
  if (!['http:', 'https:'].includes(url.protocol)) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '只支持 http/https 的本机页面地址');
  }
  if (!ALLOWED_HOSTNAMES.includes(url.hostname)) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '只支持本机回环地址的页面');
  }
  if (url.username || url.password) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '页面地址不能包含账号密码');
  }
  if (!url.port) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '页面地址必须带明确的端口');
  }
  return normalizeTargetPort(Number(url.port));
}

/**
 * 从一行日志里解析「服务在哪个端口就绪」。
 *
 * @param {string} line 一行输出。
 * @returns {number|null} 端口号；日志不匹配时 null。
 */
function parseListeningPort(line) {
  if (typeof line !== 'string') {
    return null;
  }
  const matched = READY_LINE_PATTERN.exec(line);
  if (!matched) {
    return null;
  }
  const captured = typeof matched[1] === 'string' ? Number(matched[1]) : Number.NaN;
  return Number.isSafeInteger(captured) && captured > 0 ? captured : 0;
}

/**
 * 判断某行日志是否「正是本实例在期望端口上就绪」。
 *
 * <p>返回 0 表示命中但日志没写端口（上游早期版本的形态）——此时仍要由 HTTP 探活做第二判据。</p>
 *
 * @param {string} line 一行输出。
 * @param {number} port 期望端口。
 * @returns {boolean} 命中为 true。
 */
function matchesReadyLine(line, port) {
  const parsed = parseListeningPort(line);
  if (parsed === null) {
    return false;
  }
  return parsed === 0 || parsed === port;
}

/**
 * 在给定区间里挑第一个没被占用的端口（纯函数，便于单测）。
 *
 * @param {number} min 下界（含）。
 * @param {number} max 上界（含）。
 * @param {Iterable<number>} taken 已被占用的端口。
 * @returns {number} 可用端口；区间耗尽返回 0。
 */
function pickEditorPort(min, max, taken) {
  const used = new Set(taken instanceof Set ? taken : Array.from(taken || []));
  for (let port = min; port <= max; port += 1) {
    if (!used.has(port)) {
      return port;
    }
  }
  return 0;
}

/**
 * 环形日志：只保留最近 N 行，供状态上报与失败排障。
 *
 * @param {number} limit 保留行数。
 * @returns {{push: (line: string) => void, tail: (count?: number) => string[], all: () => string[]}}
 *   日志缓冲。
 */
function createRingLog(limit) {
  const capacity = Number.isSafeInteger(limit) && limit > 0 ? limit : RING_LOG_LIMIT;
  const lines = [];
  return {
    push(line) {
      if (typeof line !== 'string') {
        return;
      }
      // 上游日志带进度动画控制符；去掉 ANSI 与裸 CR，避免界面里出现乱码方块。
      const cleaned = line.replace(/\u001b\[[0-9;]*[A-Za-z]/g, '').replace(/\r/g, '').trimEnd();
      if (!cleaned) {
        return;
      }
      lines.push(cleaned);
      if (lines.length > capacity) {
        lines.splice(0, lines.length - capacity);
      }
    },
    tail(count) {
      const size = Number.isSafeInteger(count) && count > 0 ? count : 20;
      return lines.slice(-size);
    },
    all() {
      return [...lines];
    },
  };
}

/**
 * 停服前的「排空」判定（纯函数）。
 *
 * @param {{elapsedMs: number, quietMs: number, timeoutMs?: number, quietWindowMs?: number}} input
 *   已等待时长、当前已安静的时长、总超时、安静窗口。
 * @returns {'drained'|'continue'|'force'} 判定结果。
 */
function resolveDrainDecision({elapsedMs, quietMs, timeoutMs = DRAIN_TIMEOUT_MS, quietWindowMs = DRAIN_QUIET_MS}) {
  if (quietMs >= quietWindowMs) {
    return 'drained';
  }
  if (elapsedMs >= timeoutMs) {
    return 'force';
  }
  return 'continue';
}

/**
 * 工作区指纹（只用于日志文件名，避免把完整路径写进文件名）。
 *
 * @param {string} workspaceRoot 工作区绝对路径。
 * @returns {string} 12 位十六进制指纹。
 */
function hashWorkspace(workspaceRoot) {
  return crypto.createHash('sha1').update(String(workspaceRoot)).digest('hex').slice(0, 12);
}

/**
 * 校验并规范化工作区根目录：必须存在、必须是目录、取真实路径。
 *
 * @param {string} workspaceRoot 调用方解析出来的候选目录。
 * @returns {Promise<string>} realpath 后的目录。
 * @throws {Error} 不存在 / 不是目录 / 不可读时抛 `WORKSPACE_UNAVAILABLE`。
 */
async function assertWorkspaceRoot(workspaceRoot) {
  if (typeof workspaceRoot !== 'string' || !workspaceRoot.trim()) {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话没有可用的本地工作目录');
  }
  let realRoot;
  try {
    realRoot = await fsp.realpath(workspaceRoot);
  } catch {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话工作目录不存在或不可访问');
  }
  let stat;
  try {
    stat = await fsp.stat(realRoot);
  } catch {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话工作目录不可访问');
  }
  if (!stat.isDirectory()) {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话工作目录不是一个文件夹');
  }
  return realRoot;
}

/**
 * 列出工作区根下残留的上游临时文件（`.glide-*.tmp`）。
 *
 * @param {string} workspaceRoot 工作区绝对路径。
 * @returns {Promise<string[]>} 残留文件名列表（读不到目录时返回空数组并记 warning 由调用方处理）。
 */
async function scanResidualTempFiles(workspaceRoot) {
  try {
    const entries = await fsp.readdir(workspaceRoot, {withFileTypes: true});
    return entries.filter((entry) => entry.isFile() && TEMP_FILE_PATTERN.test(entry.name)).map((entry) => entry.name);
  } catch {
    return [];
  }
}

/**
 * 探测端口是否已被别的进程监听。
 *
 * @param {number} port 端口号。
 * @param {number} timeoutMs 连接超时。
 * @returns {Promise<boolean>} 已被监听为 true。
 */
function isPortOpen(port, timeoutMs = 600) {
  return new Promise((resolve) => {
    const socket = net.connect({host: '127.0.0.1', port});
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
 * 探测编辑器根是否返回 200（就绪的第二判据）。
 *
 * @param {number} port 编辑器端口。
 * @param {number} timeoutMs 请求超时。
 * @returns {Promise<boolean>} 返回 200 为 true。
 */
async function probeHttp(port, timeoutMs = 3000) {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/`, {
      method: 'GET',
      redirect: 'error',
      signal: AbortSignal.timeout(timeoutMs),
      headers: {Accept: 'text/html'},
    });
    // 只要状态码，不读 body：425KB 的编辑器 HTML 读进内存没有意义。
    if (response.body && typeof response.body.cancel === 'function') {
      await response.body.cancel().catch(() => {});
    }
    return response.status === 200;
  } catch {
    return false;
  }
}

/**
 * 运行时候选列表（顺序即优先级）：Electron 自带 Node → 系统 node。
 *
 * <p><b>这里不做任何预探测。</b>历史做法是先跑一次 `cli.js --version` 判断「可用不可用」，
 * 结果是冷启动偶发超时就把明明能用的 Electron 判成不可用、退化到用户机器上可能不存在的系统 node
 * （假阴性）。现在改成：直接 spawn 真启动，只有**真实启动失败**（spawn 报错 / 立刻非 0 退出 /
 * 到点没有 listening 行）才回落下一个候选。</p>
 *
 * @param {string} [execPath] Electron 可执行文件路径（默认 `process.execPath`）。
 * @returns {Array<{command: string, envPatch: Record<string, string>, source: 'electron'|'system-node'}>}
 *   候选运行时。
 */
function resolveRuntimeCandidates(execPath = process.execPath) {
  const electronPath = typeof execPath === 'string' && execPath ? execPath : process.execPath;
  return [
    {command: electronPath, envPatch: {ELECTRON_RUN_AS_NODE: '1'}, source: 'electron'},
    {command: 'node', envPatch: {}, source: 'system-node'},
  ];
}

/**
 * 这个错误是否属于「运行时起不来」（可以换下一个运行时再试）。
 *
 * @param {unknown} error 错误。
 * @returns {boolean} 可回落时 true。
 */
function isRuntimeFallbackError(error) {
  const code = error && typeof error === 'object' ? error.code : '';
  return typeof code === 'string' && RUNTIME_FALLBACK_CODES.includes(code);
}

/**
 * 杀掉进程树（Windows 上父进程退出不会带走子进程）。
 *
 * @param {number} pid 进程号。
 * @returns {Promise<void>} 结束（无论成败都不抛）。
 */
function killProcessTree(pid) {
  return new Promise((resolve) => {
    if (!Number.isSafeInteger(pid) || pid <= 0) {
      resolve();
      return;
    }
    if (process.platform === 'win32') {
      const killer = spawn('taskkill', ['/pid', String(pid), '/T', '/F'], {windowsHide: true, stdio: 'ignore'});
      killer.once('error', () => resolve());
      killer.once('exit', () => resolve());
      return;
    }
    try {
      process.kill(pid, 'SIGKILL');
    } catch {
      /* 已退出 */
    }
    resolve();
  });
}

/** 延时。 */
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * Glide 服务管理器：一个工作区一个实例，可选复用。
 */
class GlideServiceManager {
  /**
   * @param {{
   *   frontendRoot: string,
   *   isPackaged: boolean,
   *   resourcesPath: string,
   *   userDataDir: string,
   *   log?: (message: string) => void,
   *   runtimeCandidates?: Array<object>|((cliPath: string) => Array<object>),
   *   spawnImpl?: typeof spawn,
   *   readyTimeoutMs?: number,
   *   probeHttpImpl?: (port: number, timeoutMs?: number) => Promise<boolean>,
   *   isPortOpenImpl?: (port: number, timeoutMs?: number) => Promise<boolean>,
   * }} options 依赖注入（便于单测与宿主替换）。
   */
  constructor(options) {
    const {
      frontendRoot = '',
      isPackaged = false,
      resourcesPath = '',
      userDataDir = '',
      log = () => {},
      runtimeCandidates = null,
      spawnImpl = spawn,
      readyTimeoutMs = READY_TIMEOUT_MS,
      probeHttpImpl = probeHttp,
      isPortOpenImpl = isPortOpen,
    } = options || {};
    if (typeof frontendRoot !== 'string' || !frontendRoot) {
      throw new Error('GlideServiceManager 需要 frontendRoot');
    }
    this.layout = resolveGlideLayout(frontendRoot, Boolean(isPackaged), resourcesPath);
    this.userDataDir = userDataDir || path.join(frontendRoot, 'node_modules', '.tmp', 'glide-phase2');
    this.logDir = path.join(this.userDataDir, 'logs');
    this.log = typeof log === 'function' ? log : () => {};
    this.runtimeCandidatesOption = runtimeCandidates;
    this.spawn = typeof spawnImpl === 'function' ? spawnImpl : spawn;
    this.readyTimeoutMs = Number.isSafeInteger(readyTimeoutMs) && readyTimeoutMs > 0 ? readyTimeoutMs : READY_TIMEOUT_MS;
    this.probeHttp = probeHttpImpl;
    this.isPortOpen = isPortOpenImpl;
    /** @type {Map<string, object>} 工作区 → 实例 */
    this.instances = new Map();
    /** @type {object|null} 上一次真正跑通的那个运行时（下次启动优先复用，省一次回落探测） */
    this.runtime = null;
    /** @type {Promise<void>} 串行化 start/stop，避免并发抢端口 */
    this.queue = Promise.resolve();
  }

  /**
   * 本次启动要试的运行时顺序（曾跑通的那个排最前，其余保持默认优先级）。
   *
   * @returns {Array<{command: string, envPatch: Record<string, string>, source: string}>} 候选。
   */
  resolveRuntimeOrder() {
    const declared = this.runtimeCandidatesOption;
    const base = typeof declared === 'function'
      ? declared(this.layout.cliPath)
      : Array.isArray(declared) && declared.length
        ? declared
        : resolveRuntimeCandidates();
    if (!Array.isArray(base) || !base.length) {
      return resolveRuntimeCandidates();
    }
    if (this.runtime) {
      // 上次跑通的那个先试：它已经被证明能跑起来，别每次冷启动都先撞一次墙。
      const proven = base.filter((item) => item && item.source === this.runtime.source);
      const rest = base.filter((item) => !item || item.source !== this.runtime.source);
      return [...proven, ...rest];
    }
    return base;
  }

  /**
   * 串行执行一个操作（start/stop 互斥）。
   *
   * @template T
   * @param {() => Promise<T>} task 待执行任务。
   * @returns {Promise<T>} 任务结果。
   */
  withLock(task) {
    const run = this.queue.then(task, task);
    this.queue = run.then(() => undefined, () => undefined);
    return run;
  }

  /**
   * 启动（或复用）某个工作区的 Glide 服务。
   *
   * @param {{workspaceRoot: string, targetPort: number, targetUrl?: string, requestedEditorPort?: number}} request
   *   启动请求；`workspaceRoot` 必须已经由 IPC 层从后端 `hostDir` 解析并 realpath 过。
   * @returns {Promise<{editorUrl: string, editorPort: number, targetPort: number, workspaceRoot: string, pid: number, version: string, runtimeSource: string}>}
   *   启动结果。
   */
  start(request) {
    return this.withLock(async () => {
      const {workspaceRoot, targetPort, requestedEditorPort} = request || {};
      const realRoot = await assertWorkspaceRoot(workspaceRoot);
      const normalizedTarget = normalizeTargetPort(targetPort);
      if (typeof request?.targetUrl === 'string' && request.targetUrl.trim()) {
        const addressPort = resolveTargetPortFromAddress(request.targetUrl);
        // 端口必须与地址一致：Glide 的代理恒定打 targetPort，两者不一致必然白屏。
        if (addressPort !== normalizedTarget) {
          throw glideError(ERROR_CODES.BAD_REQUEST, `目标端口 ${normalizedTarget} 与地址里的端口 ${addressPort} 不一致`);
        }
      }

      const existing = this.instances.get(realRoot);
      if (existing) {
        if (existing.targetPort === normalizedTarget && existing.state === SERVICE_STATES.ready) {
          // 单实例复用：同工作区同目标端口直接返回，不重复 spawn。
          return this.toStartResult(existing);
        }
        await this.stopLocked(realRoot);
      }

      if (!this.layout.exists) {
        throw glideError(
          ERROR_CODES.RUNTIME_MISSING,
          'Glide 运行时缺失，编辑通道不可用（浏览通道保留）。请运行 npm run glide:runtime 后重试。',
        );
      }

      return this.toStartResult(await this.startWithRuntimeFallback(realRoot, normalizedTarget, requestedEditorPort));
    });
  }

  /**
   * 按候选顺序真启动，起不来就换下一个运行时。
   *
   * <p>「运行时不可用」的唯一判据是**真实启动失败**：`spawn` 报错、进程立刻非 0 退出、
   * 或等满就绪超时（日志里连 listening 行都没有）。不先做 `--version` 预探测 ——
   * 预探测在冷启动时会假阴性（明明能用却判死），把用户退化到可能不存在的系统 node。</p>
   *
   * @param {string} workspaceRoot realpath 后的工作区。
   * @param {number} targetPort 用户 dev server 端口。
   * @param {number} [requestedEditorPort] 指定编辑器端口（调试用）。
   * @returns {Promise<object>} 已就绪的实例。
   * @throws {Error} 全部候选都起不来时抛 `RUNTIME_MISSING`（原因带每个候选的失败证据）。
   */
  async startWithRuntimeFallback(workspaceRoot, targetPort, requestedEditorPort) {
    const candidates = this.resolveRuntimeOrder();
    const failures = [];
    for (const candidate of candidates) {
      // 端口按次挑选：上一个候选可能刚被 kill，端口尚未在系统层面释放。
      const editorPort = await this.chooseEditorPort(requestedEditorPort);
      const instance = await this.spawnInstance(workspaceRoot, editorPort, targetPort, candidate);
      this.instances.set(workspaceRoot, instance);
      try {
        await this.waitReady(instance);
        this.runtime = {command: candidate.command, envPatch: candidate.envPatch, source: candidate.source, version: instance.version};
        this.log(`[glide] 运行时: ${instance.runtimeSource} ${instance.version} (${this.layout.cliPath})`);
        if (failures.length) {
          // 降级必须留痕：界面不打扰用户，但日志要能查出「为什么不是 Electron」。
          this.log(`[glide] 已回落到 ${instance.runtimeSource}，原因：${failures.join(' / ')}`);
        }
        return instance;
      } catch (error) {
        const code = error && error.code ? error.code : ERROR_CODES.READY_TIMEOUT;
        instance.state = SERVICE_STATES.failed;
        instance.lastError = code;
        const tail = instance.ring.tail(2).join(' | ');
        failures.push(`${candidate.source}(${candidate.command}) ${code}${tail ? `: ${tail}` : ''}`);
        await this.killLocked(instance);
        this.instances.delete(workspaceRoot);
        if (!isRuntimeFallbackError(error)) {
          // 非「运行时起不来」的错误：换运行时也救不了，直接把结论给界面。
          throw error;
        }
        this.log(`[glide] ${candidate.source} 启动失败（${code}），改试下一个运行时`);
      }
    }
    throw glideError(
      ERROR_CODES.RUNTIME_MISSING,
      `本机没有可用的 Node 运行时（试过 ${failures.join(' / ')}），编辑通道不可用；浏览通道不受影响。`
        + ' 请安装 Node 18+ 或运行 npm run glide:runtime 后重试。',
    );
  }

  /**
   * 停止某个工作区的服务并回收副作用。
   *
   * @param {string} workspaceRoot 工作区绝对路径（realpath 前后都接受）。
   * @returns {Promise<{stopped: boolean, writesUnconfirmed: boolean, residualTempFiles: string[]}>} 停止结果。
   */
  stop(workspaceRoot) {
    return this.withLock(async () => {
      if (typeof workspaceRoot !== 'string' || !workspaceRoot) {
        return {stopped: false, writesUnconfirmed: false, residualTempFiles: []};
      }
      let key = workspaceRoot;
      try {
        key = await fsp.realpath(workspaceRoot);
      } catch {
        /* 目录已消失时仍尝试用原串匹配 */
      }
      return this.stopLocked(key);
    });
  }

  /**
   * 停止全部实例（退出、切换工作区时调用）。
   *
   * @returns {Promise<Array<{workspaceRoot: string, stopped: boolean, writesUnconfirmed: boolean}>>} 每个实例的结果。
   */
  stopAll() {
    return this.withLock(async () => {
      const results = [];
      for (const key of [...this.instances.keys()]) {
        const result = await this.stopLocked(key);
        results.push({workspaceRoot: key, ...result});
      }
      return results;
    });
  }

  /**
   * 当前所有实例的状态快照（推给渲染层）。
   *
   * @returns {Array<object>} 快照数组。
   */
  status() {
    return [...this.instances.values()].map((instance) => ({
      workspaceRoot: instance.workspaceRoot,
      editorPort: instance.editorPort,
      editorUrl: `http://127.0.0.1:${instance.editorPort}/`,
      targetPort: instance.targetPort,
      state: instance.state,
      pid: instance.pid,
      version: instance.version,
      runtimeSource: instance.runtimeSource,
      startedAt: instance.startedAt,
      lastError: instance.lastError,
      logPath: instance.logPath,
      logTail: instance.ring.tail(20),
    }));
  }

  /**
   * 停服实现（已在锁内）。
   *
   * @param {string} workspaceRoot realpath 后的工作区。
   * @returns {Promise<{stopped: boolean, writesUnconfirmed: boolean, residualTempFiles: string[]}>} 结果。
   */
  async stopLocked(workspaceRoot) {
    const instance = this.instances.get(workspaceRoot);
    if (!instance) {
      return {stopped: false, writesUnconfirmed: false, residualTempFiles: []};
    }
    instance.state = SERVICE_STATES.stopping;
    // 1) 等在途写事务安静下来（元数据文件是上游写盘活动的现成观测点）。
    const writesUnconfirmed = await this.waitForDrain(instance);
    // 2) 杀进程树。
    await this.killLocked(instance);
    // 3) 回收元数据：只有「本来不存在」才删，别人建的不动。
    await this.reclaimMetadata(instance);
    // 4) 残留临时文件检查（只报告，不删：那是用户源码目录里的证据）。
    const residualTempFiles = await scanResidualTempFiles(instance.workspaceRoot);
    if (residualTempFiles.length > 0) {
      this.log(`[glide] 停止后发现 ${residualTempFiles.length} 个 .glide-*.tmp 残留: ${residualTempFiles.join(', ')}`);
    }
    if (writesUnconfirmed) {
      this.log('[glide] 在途写入未确认：排空超时，已强制结束进程，请核对文件');
    }
    this.instances.delete(workspaceRoot);
    return {stopped: true, writesUnconfirmed, residualTempFiles};
  }

  /**
   * 等在途事务排空。
   *
   * @param {object} instance 实例。
   * @returns {Promise<boolean>} true 表示「超时强制」，即写入未确认。
   */
  async waitForDrain(instance) {
    const metadataPath = path.join(instance.workspaceRoot, METADATA_FILE);
    const startedAt = Date.now();
    let lastChangeAt = Date.now();
    let lastStamp = '';
    while (true) {
      const stamp = await this.metadataStamp(metadataPath);
      if (stamp !== lastStamp) {
        lastStamp = stamp;
        lastChangeAt = Date.now();
      }
      const decision = resolveDrainDecision({
        elapsedMs: Date.now() - startedAt,
        quietMs: Date.now() - lastChangeAt,
      });
      if (decision === 'drained') {
        return false;
      }
      if (decision === 'force') {
        return true;
      }
      await sleep(120);
    }
  }

  /**
   * 取元数据文件的「活动指纹」（mtime + size），读不到时返回固定串。
   *
   * @param {string} metadataPath 元数据文件路径。
   * @returns {Promise<string>} 指纹。
   */
  async metadataStamp(metadataPath) {
    try {
      const stat = await fsp.stat(metadataPath);
      return `${stat.mtimeMs}:${stat.size}`;
    } catch {
      return 'absent';
    }
  }

  /**
   * 杀进程树并等它真的退出。
   *
   * @param {object} instance 实例。
   * @returns {Promise<void>}
   */
  async killLocked(instance) {
    if (instance.child && !instance.child.killed) {
      try {
        instance.child.kill();
      } catch {
        /* 已退出 */
      }
    }
    await killProcessTree(instance.pid);
    // 等 exit 事件（最多 5s）；Windows 上 taskkill 后仍需给它一点时间收尾。
    const deadlineAt = Date.now() + 5000;
    while (instance.alive && Date.now() < deadlineAt) {
      await sleep(80);
    }
    if (instance.alive) {
      this.log(`[glide] 进程 ${instance.pid} 在 5s 内未确认退出`);
    }
  }

  /**
   * 回收自己创建的元数据文件。
   *
   * @param {object} instance 实例。
   * @returns {Promise<void>}
   */
  async reclaimMetadata(instance) {
    if (instance.metadataPreexisted) {
      return;
    }
    const metadataPath = path.join(instance.workspaceRoot, METADATA_FILE);
    try {
      await fsp.rm(metadataPath, {force: true});
    } catch (error) {
      this.log(`[glide] 回收 ${METADATA_FILE} 失败: ${error && error.message ? error.message : error}`);
    }
  }

  /**
   * 挑编辑器端口：先按区间挑候选，再确认真的没人监听。
   *
   * @param {number|undefined} requested 渲染层请求的端口（可选）。
   * @returns {Promise<number>} 端口号。
   * @throws {Error} 区间耗尽时抛 `PORT_EXHAUSTED`。
   */
  async chooseEditorPort(requested) {
    if (requested !== undefined && requested !== null) {
      const port = normalizeTargetPort(requested);
      if (port < EDITOR_PORT_MIN || port > EDITOR_PORT_MAX) {
        throw glideError(ERROR_CODES.BAD_REQUEST, `编辑器端口必须在 ${EDITOR_PORT_MIN}–${EDITOR_PORT_MAX} 之间`);
      }
      if (!(await this.isPortOpen(port))) {
        return port;
      }
      throw glideError(ERROR_CODES.PORT_EXHAUSTED, `端口 ${port} 已被占用，请换一个`);
    }
    const taken = new Set([...this.instances.values()].map((instance) => instance.editorPort));
    for (let attempt = 0; attempt <= EDITOR_PORT_MAX - EDITOR_PORT_MIN; attempt += 1) {
      const candidate = pickEditorPort(EDITOR_PORT_MIN, EDITOR_PORT_MAX, taken);
      if (!candidate) {
        break;
      }
      // 纯函数只排除了「本进程已知的」，实际占用还要连一下确认。
      if (!(await this.isPortOpen(candidate))) {
        return candidate;
      }
      taken.add(candidate);
    }
    throw glideError(ERROR_CODES.PORT_EXHAUSTED, `编辑器端口 ${EDITOR_PORT_MIN}–${EDITOR_PORT_MAX} 全部被占用`);
  }

  /**
   * 建实例对象并 spawn 子进程。
   *
   * @param {string} workspaceRoot realpath 后的工作区。
   * @param {number} editorPort 编辑器端口。
   * @param {number} targetPort 用户 dev server 端口。
   * @param {{command: string, envPatch?: Record<string, string>, source: string, version?: string}} runtime
   *   本次尝试的运行时（由 {@link GlideServiceManager.startWithRuntimeFallback} 逐个给出）。
   * @returns {Promise<object>} 实例。
   */
  async spawnInstance(workspaceRoot, editorPort, targetPort, runtime) {
    await fsp.mkdir(this.logDir, {recursive: true});
    const logPath = path.join(this.logDir, `glide-${hashWorkspace(workspaceRoot)}-${editorPort}.log`);
    const logStream = fs.createWriteStream(logPath, {flags: 'a'});
    const metadataPreexisted = fs.existsSync(path.join(workspaceRoot, METADATA_FILE));
    const ring = createRingLog(RING_LOG_LIMIT);
    const instance = {
      workspaceRoot,
      editorPort,
      targetPort,
      pid: 0,
      state: SERVICE_STATES.starting,
      logPath,
      logStream,
      ring,
      startedAt: Date.now(),
      metadataPreexisted,
      lastError: '',
      // 版本以落盘运行时为准（不再为拿版本号单独跑一次 `--version` 预探测）。
      version: (runtime && runtime.version) || this.layout.version,
      runtimeSource: runtime && runtime.source ? runtime.source : 'unknown',
      ready: false,
      alive: true,
      child: null,
    };

    let child;
    try {
      child = this.spawn(runtime.command, [this.layout.cliPath, String(targetPort), '--no-skills'], {
        cwd: workspaceRoot,
        env: {
          ...process.env,
          PORT: String(editorPort),
          ...(runtime.envPatch || {}),
          NO_COLOR: '1',
          FORCE_COLOR: '0',
        },
        stdio: ['ignore', 'pipe', 'pipe'],
        windowsHide: true,
      });
    } catch (error) {
      // spawn 同步抛（参数非法 / 可执行文件路径离谱）：算「这个运行时起不来」，交给回落逻辑。
      logStream.end();
      throw glideError(
        ERROR_CODES.SPAWN_FAILED,
        `Glide 服务进程启动失败（${runtime.source}: ${error instanceof Error ? error.message : String(error)}）`,
      );
    }
    instance.child = child;
    instance.pid = Number(child.pid) || 0;
    if (!instance.pid) {
      logStream.end();
      throw glideError(ERROR_CODES.SPAWN_FAILED, 'Glide 服务进程启动失败（没有拿到进程号）');
    }

    const onLine = (chunk) => {
      const text = String(chunk);
      logStream.write(text);
      for (const line of text.split(/\r?\n/)) {
        if (!line.trim()) {
          continue;
        }
        ring.push(line);
        if (!instance.ready && matchesReadyLine(line, editorPort)) {
          instance.readySignal = true;
        }
      }
    };
    child.stdout.on('data', onLine);
    child.stderr.on('data', onLine);
    child.once('error', (error) => {
      instance.alive = false;
      instance.lastError = ERROR_CODES.SPAWN_FAILED;
      ring.push(`spawn error: ${error && error.message ? error.message : error}`);
    });
    child.once('exit', (code, signal) => {
      instance.alive = false;
      ring.push(`exit code=${code} signal=${signal === undefined ? '' : signal}`);
      logStream.write(`\n[exit] code=${code} signal=${signal === undefined ? '' : signal}\n`);
      logStream.end();
      if (instance.state === SERVICE_STATES.ready) {
        // 就绪后异常退出：状态立刻暴露，界面按「服务失败」归属文案。
        instance.state = SERVICE_STATES.failed;
        instance.lastError = instance.lastError || ERROR_CODES.SPAWN_FAILED;
      }
    });
    this.log(`[glide] 启动 pid=${instance.pid} port=${editorPort} target=${targetPort} cwd=${workspaceRoot} runtime=${instance.runtimeSource}`);
    return instance;
  }

  /**
   * 等就绪：日志命中 **且** HTTP 200（两条都要）。
   *
   * @param {object} instance 实例。
   * @returns {Promise<void>}
   * @throws {Error} 超时抛 `READY_TIMEOUT`，进程提前退出抛 `SPAWN_FAILED`。
   */
  async waitReady(instance) {
    const deadlineAt = Date.now() + this.readyTimeoutMs;
    while (Date.now() < deadlineAt) {
      if (!instance.alive && instance.state !== SERVICE_STATES.ready) {
        throw glideError(ERROR_CODES.SPAWN_FAILED, `Glide 服务启动即退出（日志尾部: ${instance.ring.tail(3).join(' | ')}）`);
      }
      if (instance.readySignal && (await this.probeHttp(instance.editorPort))) {
        instance.state = SERVICE_STATES.ready;
        instance.lastError = '';
        this.log(`[glide] 就绪 http://127.0.0.1:${instance.editorPort}/`);
        return;
      }
      await sleep(READY_POLL_MS);
    }
    // 「到点没 listening 行」也是运行时不可用的证据（不是业务失败），可以换下一个候选。
    throw glideError(
      ERROR_CODES.READY_TIMEOUT,
      `Glide 服务 ${this.readyTimeoutMs / 1000}s 内未就绪（日志尾部: ${instance.ring.tail(3).join(' | ')}）`,
    );
  }

  /**
   * 把实例转成 IPC 结果。
   *
   * @param {object} instance 实例。
   * @returns {object} `GlideStartResult`。
   */
  toStartResult(instance) {
    return {
      editorUrl: `http://127.0.0.1:${instance.editorPort}/`,
      editorPort: instance.editorPort,
      targetPort: instance.targetPort,
      workspaceRoot: instance.workspaceRoot,
      pid: instance.pid,
      version: instance.version,
      runtimeSource: instance.runtimeSource,
    };
  }
}

/**
 * 从后端解析工作区根目录（**唯一**合法来源）。
 *
 * <p>渲染层只能提交 `{baseUrl, sessionId}`，路径一概不许传：`session → workspaceId → hostDir`
 * 全在主进程完成，最后 `realpath` 复核。这套口径与 `file-preview.cjs` 完全一致，
 * 直接复用它的 `resolveLocalBase`，避免出现第二份回环校验。</p>
 *
 * @param {{baseUrl: string, sessionId: string|number, fetchImpl?: typeof fetch}} request 解析请求。
 * @returns {Promise<{workspaceRoot: string, sessionId: string, base: string}>} 真实工作区目录。
 * @throws {Error} 服务不可达 / 会话或工作区不存在 / 没有宿主目录。
 */
async function resolveWorkspaceRoot(request, fetchImpl = fetch) {
  const base = resolveLocalBase(request && request.baseUrl);
  const sessionId = String(request && request.sessionId !== undefined ? request.sessionId : '');
  if (!/^\d+$/.test(sessionId)) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '请先创建会话后再进入编辑通道');
  }
  const fetchJson = async (endpoint) => {
    let response;
    try {
      response = await fetchImpl(base + endpoint, {signal: AbortSignal.timeout(5000), redirect: 'error'});
    } catch {
      throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '无法连接本地服务，请检查服务状态');
    }
    if (!response.ok) {
      throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '无法读取会话工作空间，请检查本地服务');
    }
    const payload = await response.json().catch(() => null);
    if (!payload || payload.code !== 1 || !payload.data) {
      throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话或工作空间不存在');
    }
    return payload.data;
  };
  const session = await fetchJson(`/session/${sessionId}`);
  const workspaceId = String(session && session.workspaceId !== undefined ? session.workspaceId : '');
  if (!/^\d+$/.test(workspaceId)) {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话没有绑定工作空间');
  }
  const workspace = await fetchJson(`/workspace/find/${workspaceId}`);
  const hostDir = typeof workspace.hostDir === 'string' ? workspace.hostDir : '';
  if (!hostDir) {
    throw glideError(ERROR_CODES.WORKSPACE_UNAVAILABLE, '会话没有可用的本地工作目录');
  }
  const workspaceRoot = await assertWorkspaceRoot(hostDir);
  return {workspaceRoot, sessionId, base};
}

/**
 * 校验预填路径：必须是 `/__glide_proxy__/...` 的相对路径（带 hash 也允许）。
 *
 * <p>为什么只接受相对路径：绝对 URL 会被上游 `loadApp()` 丢弃 hash（F14），
 * 而深层路径/query/hash 正是要预填的东西。带上 `http://` 反而会丢信息。</p>
 *
 * @param {unknown} value 渲染层提交的路径。
 * @returns {string} 校验后的路径。
 * @throws {Error} 不是代理路径时抛 `BAD_REQUEST`。
 */
function normalizeProxyPath(value) {
  if (typeof value !== 'string' || !value.trim()) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '预填路径不能为空');
  }
  const trimmed = value.trim();
  if (trimmed.includes('://') || trimmed.startsWith('//') || trimmed.includes('@')) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '预填路径必须是 /__glide_proxy__/ 开头的相对路径');
  }
  if (!trimmed.startsWith('/__glide_proxy__/')) {
    throw glideError(ERROR_CODES.BAD_REQUEST, '预填路径必须以 /__glide_proxy__/ 开头');
  }
  return trimmed;
}

/** 新增的 IPC 通道名（与设计 §3.2 一致）。 */
const GLIDE_CHANNELS = Object.freeze({
  start: 'glide:start',
  stop: 'glide:stop',
  status: 'glide:status',
  prefill: 'glide:prefill',
  state: 'glide:state',
});

/**
 * 深度 1、origin 匹配的子 frame。
 *
 * @param {import('electron').WebContents} webContents 宿主 webContents。
 * @param {string} origin 目标 origin。
 * @returns {import('electron').WebFrameMain|null} 命中的 frame。
 */
function findEditorFrame(webContents, origin) {
  let frames = [];
  try {
    frames = webContents.mainFrame && Array.isArray(webContents.mainFrame.frames) ? webContents.mainFrame.frames : [];
  } catch {
    frames = [];
  }
  for (const frame of frames) {
    let url = '';
    try {
      url = typeof frame.url === 'string' ? frame.url : '';
    } catch {
      url = '';
    }
    if (!url) {
      continue;
    }
    try {
      if (new URL(url).origin === origin) {
        return frame;
      }
    } catch {
      /* about:blank 等非 URL 帧跳过 */
    }
  }
  return null;
}

/**
 * 注册 Glide 编辑通道的 IPC（启动 / 停止 / 状态 / 预填 / 状态推送）。
 *
 * @param {{
 *   ipcMain: import('electron').IpcMain,
 *   getWindow: () => import('electron').BrowserWindow|null,
 *   getSession: () => import('electron').Session|null,
 *   frontendRoot: string,
 *   isPackaged: boolean,
 *   resourcesPath: string,
 *   userDataDir?: string,
 *   log?: (message: string) => void,
 *   fetchImpl?: typeof fetch,
 * }} deps 主进程注入。
 * @returns {{close: () => void, stopAll: () => Promise<Array<object>>, manager: GlideServiceManager}}
 *   注销钩子与停止入口（退出时由 `main.cjs` 调用 `stopAll`）。
 */
function registerGlideService(deps) {
  const {
    ipcMain,
    getWindow,
    getSession,
    frontendRoot,
    isPackaged,
    resourcesPath,
    userDataDir = '',
    log = () => {},
    fetchImpl = fetch,
  } = deps || {};
  if (!ipcMain || typeof getWindow !== 'function') {
    throw new Error('registerGlideService 需要 ipcMain 与 getWindow');
  }
  const {installGlideFrameHeaderPolicy} = require('./glide-frame-headers.cjs');
  const manager = new GlideServiceManager({frontendRoot, isPackaged, resourcesPath, userDataDir, log});
  /** @type {ReturnType<typeof installGlideFrameHeaderPolicy>|null} */
  let policy = null;

  const ensurePolicy = () => {
    if (policy) {
      return policy;
    }
    const session = typeof getSession === 'function' ? getSession() : null;
    if (!session) {
      throw glideError(ERROR_CODES.SPAWN_FAILED, '主窗口会话尚未就绪，无法安装嵌入策略');
    }
    policy = installGlideFrameHeaderPolicy(session);
    return policy;
  };

  /**
   * 来源校验：只接受主窗口主 frame 的调用。
   *
   * @param {any} event IPC 事件。
   * @throws {Error} 来源不合法时抛。
   */
  const assertSender = (event) => {
    const window = getWindow();
    if (!window || window.isDestroyed() || !event || event.sender !== window.webContents) {
      throw glideError(ERROR_CODES.BAD_REQUEST, '编辑通道只能从主窗口调用');
    }
    if (event.senderFrame && event.senderFrame !== window.webContents.mainFrame) {
      throw glideError(ERROR_CODES.BAD_REQUEST, '编辑通道只能从主窗口主框架调用');
    }
  };

  /** 把当前状态推给渲染层（推送失败忽略：窗口可能正在关闭）。 */
  const broadcast = () => {
    const window = getWindow();
    if (!window || window.isDestroyed()) {
      return;
    }
    try {
      window.webContents.send(GLIDE_CHANNELS.state, manager.status());
    } catch {
      /* 窗口正在销毁 */
    }
  };

  /**
   * 统一包装 handler：来源校验 + 错误收口成 `{ok}` 形状（与阶段一一致）。
   *
   * @param {(event: any, request: any) => Promise<any>} handler 实际处理函数。
   * @returns {(event: any, request: any) => Promise<object>} IPC handler。
   */
  const run = (handler) => async (event, request) => {
    try {
      assertSender(event);
      return {ok: true, data: await handler(event, request)};
    } catch (error) {
      const code = error && typeof error.code === 'string' && ERROR_CODES[error.code] ? error.code : undefined;
      const message = error instanceof Error && error.message ? error.message : '编辑通道操作失败，请重试';
      return code ? {ok: false, error: message, code} : {ok: false, error: message};
    } finally {
      broadcast();
    }
  };

  ipcMain.handle(GLIDE_CHANNELS.start, run(async (_event, request) => {
    const targetUrl = request && request.targetUrl;
    if (typeof targetUrl !== 'string' || !targetUrl.trim()) {
      throw glideError(ERROR_CODES.BAD_REQUEST, '请先填写本机项目页面地址');
    }
    let parsed;
    try {
      parsed = new URL(targetUrl.trim());
    } catch {
      throw glideError(ERROR_CODES.BAD_REQUEST, '页面地址格式不正确');
    }
    // 编辑入口只接受 http 回环（计划 §3.1）：https/远程一律拒绝并说明。
    if (parsed.protocol !== 'http:') {
      throw glideError(ERROR_CODES.BAD_REQUEST, '编辑通道只支持 http 本机地址（https 与远程地址仅可浏览）');
    }
    const targetPort = resolveTargetPortFromAddress(targetUrl);
    const {workspaceRoot} = await resolveWorkspaceRoot(
      {baseUrl: request && request.baseUrl, sessionId: request && request.sessionId},
      fetchImpl,
    );
    const activePolicy = ensurePolicy();
    const result = await manager.start({
      workspaceRoot,
      targetPort,
      targetUrl,
      requestedEditorPort: request && request.requestedEditorPort,
    });
    activePolicy.allowPort(result.editorPort);
    return result;
  }));

  ipcMain.handle(GLIDE_CHANNELS.stop, run(async () => {
    const results = await manager.stopAll();
    if (policy) {
      for (const port of policy.ports()) {
        policy.disallowPort(port);
      }
    }
    return {stopped: results.some((entry) => entry.stopped), writesUnconfirmed: results.some((entry) => entry.writesUnconfirmed)};
  }));

  ipcMain.handle(GLIDE_CHANNELS.status, run(async () => manager.status()));

  ipcMain.handle(GLIDE_CHANNELS.prefill, run(async (_event, request) => {
    const editorOrigin = typeof (request && request.editorOrigin) === 'string' ? request.editorOrigin.trim() : '';
    if (!editorOrigin) {
      throw glideError(ERROR_CODES.BAD_REQUEST, '预填需要编辑器 origin');
    }
    let normalizedOrigin;
    try {
      const parsed = new URL(editorOrigin);
      if (parsed.protocol !== 'http:' || !ALLOWED_HOSTNAMES.includes(parsed.hostname)) {
        throw new Error('bad origin');
      }
      normalizedOrigin = parsed.origin;
    } catch {
      throw glideError(ERROR_CODES.BAD_REQUEST, '编辑器 origin 必须是 http 回环地址');
    }
    const proxyPath = normalizeProxyPath(request && request.proxyPath);
    const window = getWindow();
    if (!window || window.isDestroyed()) {
      throw glideError(ERROR_CODES.BAD_REQUEST, '主窗口不可用');
    }
    const frame = findEditorFrame(window.webContents, normalizedOrigin);
    if (!frame) {
      // fail-soft：找不到编辑器帧就报 applied:false，渲染层给「把路径粘到 Glide 地址栏」的提示。
      return {applied: false, reason: 'EDITOR_FRAME_NOT_FOUND'};
    }
    const script = `(() => {
      const input = document.getElementById('app-url');
      if (input) { input.value = ${JSON.stringify(proxyPath)}; }
      if (typeof loadApp === 'function') { loadApp(${JSON.stringify(proxyPath)}); return true; }
      return false;
    })()`;
    let applied = false;
    try {
      applied = Boolean(await frame.executeJavaScript(script, false));
    } catch {
      applied = false;
    }
    return {applied, reason: applied ? '' : 'EDITOR_HOOK_UNAVAILABLE'};
  }));

  /** 清空端口集合 + 摘 handler（退出时调用）。 */
  const close = () => {
    if (policy) {
      for (const port of policy.ports()) {
        policy.disallowPort(port);
      }
      policy.dispose();
      policy = null;
    }
    for (const channel of Object.values(GLIDE_CHANNELS)) {
      if (channel === GLIDE_CHANNELS.state) {
        continue;
      }
      try {
        ipcMain.removeHandler(channel);
      } catch {
        /* 未注册 */
      }
    }
  };

  return {close, stopAll: () => manager.stopAll(), manager};
}

module.exports = {
  GlideServiceManager,
  registerGlideService,
  resolveWorkspaceRoot,
  normalizeProxyPath,
  findEditorFrame,
  resolveGlideLayout,

  normalizeTargetPort,
  resolveTargetPortFromAddress,
  parseListeningPort,
  matchesReadyLine,
  pickEditorPort,
  createRingLog,
  resolveDrainDecision,
  hashWorkspace,
  assertWorkspaceRoot,
  scanResidualTempFiles,
  resolveRuntimeCandidates,
  isRuntimeFallbackError,
  isPortOpen,
  probeHttp,
  EDITOR_PORT_MIN,
  EDITOR_PORT_MAX,
  TARGET_PORT_MIN,
  TARGET_PORT_MAX,
  READY_TIMEOUT_MS,
  DRAIN_TIMEOUT_MS,
  DRAIN_QUIET_MS,
  RING_LOG_LIMIT,
  METADATA_FILE,
  TEMP_FILE_PATTERN,
  SERVICE_STATES,
  ERROR_CODES,
  ALLOWED_HOSTNAMES,
  GLIDE_CHANNELS,
};
