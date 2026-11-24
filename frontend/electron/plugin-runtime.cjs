/**
 * 插件 node 运行时宿主（Electron 主进程）。
 *
 * <p>带原生依赖的插件（终端要 node-pty）跑不了渲染进程：`nodeIntegration:false` +
 * `contextIsolation:true` 下它拿不到 `child_process`，宿主也不打算开。所以每个声明
 * `runtime.node` 的插件在自己的目录里起一个 `utilityProcess`，跑在用户账号下。</p>
 *
 * <p><b>它不是沙箱。</b>utilityProcess 与宿主同权限，插件能读写用户的文件。能拦的只有
 * 「装之前你要不要」——`native` 权限 + 安装时的能力确认；运行期这里只管生命周期与限额。</p>
 *
 * <p>子进程协议（插件入口自己实现，宿主只认这三种消息，其余一律丢弃）：</p>
 * <pre>
 *   宿主 → 插件  {t:'req', id, method, params?}
 *   插件 → 宿主  {t:'res', id, ok:true, result?} | {t:'res', id, ok:false, error}
 *   插件 → 宿主  {t:'evt', event, payload?}
 * </pre>
 *
 * <p>为什么不给插件一份宿主侧的 bootstrap/kit 文件：插件入口必须落在插件目录（用户可写、
 * 非 asar）里才能被 fork，跨 asar `require` 没必要冒险；协议只有三种消息，宿主侧照实现
 * 一遍校验就够，多一个随包文件反而多一处打包链路要同步。</p>
 *
 * <p><b>回收三处</b>：插件停用/卸载（渲染层 dispose + 覆盖安装前停止）、窗口销毁与页面重载
 * （`stopAll`）、子进程自己退出或崩（结算所有在飞请求并推事件）。漏掉任何一处，
 * 用户重载几次页面就会撞上进程数上限，进而误以为插件坏了。</p>
 */
const path = require('node:path');
const {inspectPluginAt, resolvePluginDir, sanitizePluginId} = require('./plugins-manager.cjs');

/** 同时在跑的插件运行时上限：插件进程是用户级权限，数量必须封顶。 */
const MAX_RUNTIME_PROCESSES = 4;
/** 等 `spawn` 的上限：fork 失败时 Electron 不一定抛错，只会静默 exit。 */
const SPAWN_TIMEOUT_MS = 15000;
/** 单次 RPC 上限：没有它，插件一个不回的请求就能让调用方永远挂着。 */
const REQUEST_TIMEOUT_MS = 30000;
/** 诊断尾部：只留近期 stderr，够定位启动失败，不会把内存当日志文件用。 */
const MAX_LOG_LINES = 40;
const MAX_LOG_LINE_CHARS = 400;
const RUNTIME_EVENT_CHANNEL = 'plugins:runtime-event';

/**
 * 传给插件进程的环境变量白名单。
 *
 * <p>不用 `{...process.env}`：宿主环境里有模型密钥、更新令牌这类东西，把它们交给任意
 * 装进来的插件等于白送。这里只给「起进程、找命令、定位用户目录」必需的项。</p>
 */
const CHILD_ENV_KEYS = [
  'PATH', 'Path', 'SystemRoot', 'windir', 'SystemDrive', 'COMSPEC', 'PATHEXT',
  'TEMP', 'TMP', 'USERPROFILE', 'HOMEDRIVE', 'HOMEPATH', 'APPDATA', 'LOCALAPPDATA', 'PROGRAMDATA',
  'ProgramFiles', 'ProgramFiles(x86)', 'ProgramW6432', 'NUMBER_OF_PROCESSORS', 'PROCESSOR_ARCHITECTURE',
  'USERNAME', 'USERDOMAIN', 'LOGONSERVER', 'HOME', 'SHELL', 'LANG', 'LC_ALL', 'TERM',
];

function buildChildEnv(pluginId, dir, baseEnv = process.env) {
  const env = {};
  for (const key of CHILD_ENV_KEYS) {
    if (typeof baseEnv[key] === 'string') env[key] = baseEnv[key];
  }
  env.LX_PLUGIN_ID = pluginId;
  env.LX_PLUGIN_DIR = dir;
  // 插件自带依赖的位置（manifest.dependencies 校验的就是它），插件用 createRequire 从这里解析
  env.LX_PLUGIN_DEPS = path.join(dir, 'deps', 'node_modules');
  return env;
}

/** 追加诊断：按行切、单行截断、总量封顶。 */
function appendLog(lines, chunk) {
  for (const raw of String(chunk).split(/\r?\n/)) {
    const line = raw.trim();
    if (!line) continue;
    lines.push(line.length > MAX_LOG_LINE_CHARS ? `${line.slice(0, MAX_LOG_LINE_CHARS)}…` : line);
  }
  if (lines.length > MAX_LOG_LINES) lines.splice(0, lines.length - MAX_LOG_LINES);
}

function toErrorText(err) {
  return err instanceof Error ? err.message : String(err);
}

/**
 * 插件运行时进程表。
 *
 * @param {object} options
 * @param {(spec: {modulePath: string, args: string[], options: object}) => object} options.fork
 *   注入点：生产传 `utilityProcess.fork`，单测传假子进程，这样进程表逻辑不用真起进程。
 * @param {(pluginId: string) => string} options.resolveDir 按 id 定位插件目录（内置优先）。
 * @param {(dir: string) => object} [options.inspect] 加载前体检，默认复用安装器那一套。
 * @param {(payload: object) => void} [options.onEvent] 往渲染层推事件（退出、插件自推事件）。
 */
function createPluginRuntimeHost(options) {
  const fork = options.fork;
  const resolveDir = options.resolveDir;
  const inspect = options.inspect ?? inspectPluginAt;
  const onEvent = options.onEvent ?? (() => {});
  const requestTimeoutMs = options.requestTimeoutMs ?? REQUEST_TIMEOUT_MS;
  const spawnTimeoutMs = options.spawnTimeoutMs ?? SPAWN_TIMEOUT_MS;
  const maxProcesses = options.maxProcesses ?? MAX_RUNTIME_PROCESSES;
  const baseEnv = options.baseEnv ?? process.env;

  /** pluginId → 会话。崩掉的会话留着，界面才能显示退出原因；下次 start 才替换。 */
  const sessions = new Map();
  let seq = 0;

  function countLive() {
    let count = 0;
    for (const session of sessions.values()) {
      if (session.status === 'running' || session.status === 'starting') count += 1;
    }
    return count;
  }

  function settleAll(session, err) {
    for (const [id, pending] of session.pending) {
      clearTimeout(pending.timer);
      session.pending.delete(id);
      pending.reject(err);
    }
  }

  function handleMessage(session, raw) {
    if (!raw || typeof raw !== 'object') return;
    if (raw.t === 'res') {
      const pending = session.pending.get(raw.id);
      // 迟到的应答（已超时或已停止）直接丢：调用方早被拒了，再结算一次只会多一个 unhandled
      if (!pending) return;
      session.pending.delete(raw.id);
      clearTimeout(pending.timer);
      if (raw.ok === false) pending.reject(new Error(typeof raw.error === 'string' ? raw.error : '插件运行时调用失败'));
      else pending.resolve(raw.result);
      return;
    }
    if (raw.t === 'evt') {
      if (typeof raw.event !== 'string' || !raw.event) return;
      onEvent({pluginId: session.pluginId, kind: 'event', event: raw.event, payload: raw.payload});
    }
  }

  function handleExit(session, code) {
    if (session.spawnTimer) {
      clearTimeout(session.spawnTimer);
      session.spawnTimer = null;
    }
    const wasStarting = session.status === 'starting';
    settleAll(session, new Error(`插件 ${session.pluginId} 的 node 运行时已退出（code=${code}）`));
    session.exit = {code, at: Date.now()};
    if (session.stopRequested) {
      session.status = 'stopped';
      return;
    }
    session.status = 'crashed';
    const stderrTail = session.logs.stderr.slice(-5);
    console.warn(`插件运行时异常退出: plugin=${session.pluginId}, code=${code}, stderr=${stderrTail[stderrTail.length - 1] ?? ''}`);
    onEvent({pluginId: session.pluginId, kind: 'exit', code, starting: wasStarting, stderrTail});
  }

  function start(rawId, ownerId) {
    const pluginId = sanitizePluginId(rawId);
    if (!pluginId) return Promise.reject(new Error('插件 ID 非法'));
    const existing = sessions.get(pluginId);
    if (existing && (existing.status === 'running' || existing.status === 'starting')) {
      return Promise.resolve({status: existing.status, pid: existing.pid ?? null});
    }
    if (countLive() >= maxProcesses) {
      return Promise.reject(new Error(`插件运行时进程数已达上限（${maxProcesses} 个），请先停用其它插件`));
    }

    let dir;
    let report;
    try {
      dir = resolveDir(pluginId);
      report = inspect(dir);
    } catch (err) {
      return Promise.reject(err);
    }
    if (!report.ok) {
      const first = report.errors?.[0];
      return Promise.reject(new Error(first ? first.message : `插件 ${pluginId} 体检未通过，无法启动 node 运行时`));
    }
    // inspect 给的 runtime 是 `{entry}`（相对插件目录），不是 manifest 里的 `{node}`
    const runtimeEntry = report.runtime?.entry;
    if (!runtimeEntry) {
      return Promise.reject(new Error(`插件 ${pluginId} 没有声明 runtime.node，无法启动 node 运行时`));
    }

    const modulePath = path.join(dir, runtimeEntry);
    const session = {
      pluginId,
      dir,
      ownerId: typeof ownerId === 'number' ? ownerId : null,
      status: 'starting',
      pid: null,
      startedAt: Date.now(),
      pending: new Map(),
      logs: {stdout: [], stderr: []},
      stopRequested: false,
      exit: null,
      spawnTimer: null,
      child: null,
    };
    sessions.set(pluginId, session);

    let child;
    try {
      child = fork({
        modulePath,
        args: [],
        options: {
          cwd: dir,
          stdio: 'pipe',
          serviceName: `lx-plugin-${pluginId}`,
          env: buildChildEnv(pluginId, dir, baseEnv),
        },
      });
    } catch (err) {
      sessions.delete(pluginId);
      return Promise.reject(new Error(`插件 ${pluginId} 的 node 运行时启动失败：${toErrorText(err)}`));
    }
    session.child = child;

    return new Promise((resolve, reject) => {
      let settled = false;
      child.once('spawn', () => {
        if (session.status !== 'starting') return;
        if (session.spawnTimer) {
          clearTimeout(session.spawnTimer);
          session.spawnTimer = null;
        }
        session.status = 'running';
        session.pid = typeof child.pid === 'number' ? child.pid : null;
        settled = true;
        console.log(`插件运行时已启动: plugin=${pluginId}, pid=${session.pid}`);
        resolve({status: 'running', pid: session.pid});
      });
      child.on('message', msg => handleMessage(session, msg));
      // fork 拿到对象不等于进程起来了：入口不存在时 Electron 只会静默 exit(1)，
      // 所以 spawn 与 exit 谁先到算谁。
      child.on('exit', code => {
        handleExit(session, code);
        if (!settled) {
          settled = true;
          reject(new Error(`插件 ${pluginId} 的 node 运行时启动失败（退出码 ${code}）`));
        }
      });
      child.stdout?.on('data', chunk => appendLog(session.logs.stdout, chunk));
      child.stderr?.on('data', chunk => appendLog(session.logs.stderr, chunk));

      session.spawnTimer = setTimeout(() => {
        if (settled) return;
        settled = true;
        session.stopRequested = true;
        try {
          child.kill();
        } catch {
          // 已经死掉的进程 kill 会抛，忽略即可
        }
        session.status = 'stopped';
        sessions.delete(pluginId);
        reject(new Error(`插件 ${pluginId} 的 node 运行时启动超时（${spawnTimeoutMs}ms）`));
      }, spawnTimeoutMs);
    });
  }

  function call(rawId, method, params) {
    const pluginId = sanitizePluginId(rawId);
    if (!pluginId) return Promise.reject(new Error('插件 ID 非法'));
    if (typeof method !== 'string' || !method.trim()) return Promise.reject(new Error('运行时调用缺少方法名'));
    const session = sessions.get(pluginId);
    if (!session || session.status !== 'running') {
      return Promise.reject(new Error(`插件 ${pluginId} 的 node 运行时未启动`));
    }
    const id = `r${++seq}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        session.pending.delete(id);
        reject(new Error(`插件运行时调用超时：${method}`));
      }, requestTimeoutMs);
      session.pending.set(id, {resolve, reject, timer});
      try {
        session.child.postMessage({t: 'req', id, method: method.trim(), params});
      } catch (err) {
        clearTimeout(timer);
        session.pending.delete(id);
        reject(new Error(`向插件运行时发送失败：${toErrorText(err)}`));
      }
    });
  }

  function stop(rawId) {
    const pluginId = sanitizePluginId(rawId);
    if (!pluginId) throw new Error('插件 ID 非法');
    const session = sessions.get(pluginId);
    if (!session) return {status: 'stopped'};
    session.stopRequested = true;
    settleAll(session, new Error(`插件 ${pluginId} 的 node 运行时已停止`));
    if (session.spawnTimer) {
      clearTimeout(session.spawnTimer);
      session.spawnTimer = null;
    }
    sessions.delete(pluginId);
    session.status = 'stopped';
    try {
      session.child?.kill();
    } catch {
      // 子进程可能已经退出
    }
    console.log(`插件运行时已停止: plugin=${pluginId}`);
    return {status: 'stopped'};
  }

  /** 停掉指定渲染进程名下的会话；不传 ownerId 就全停（应用退出、窗口销毁）。 */
  function stopAll(ownerId) {
    const targets = [...sessions.values()].filter(
      session => ownerId === undefined || session.ownerId === null || session.ownerId === ownerId,
    );
    for (const session of targets) stop(session.pluginId);
    return {stopped: targets.length};
  }

  function status(rawId) {
    const pluginId = sanitizePluginId(rawId);
    if (!pluginId) throw new Error('插件 ID 非法');
    const session = sessions.get(pluginId);
    if (!session) return {pluginId, status: 'stopped', pid: null, startedAt: null, exit: null, diagnostics: []};
    return {
      pluginId,
      status: session.status,
      pid: session.pid,
      startedAt: session.startedAt,
      exit: session.exit,
      diagnostics: session.logs.stderr.slice(-10),
    };
  }

  return {start, call, stop, stopAll, status};
}

/**
 * 注册插件运行时的 IPC。
 *
 * <p>`plugins:runtime-start` 的目录解析与体检都走安装器那一套：能装进来的插件才能起进程,
 * 且必须带 `native` 权限 —— 那是安装时用户确认过的硬门槛，运行期再判一次，因为
 * 「装完再改清单」这条路一直开着。</p>
 */
function registerPluginRuntime(options) {
  const {ipcMain, utilityProcess, userDataDir, builtinPluginsRoot, getWindow, assertTrustedSender} = options;
  const pluginsRoot = path.resolve(userDataDir, 'plugins');
  const builtinRoot = builtinPluginsRoot ? path.resolve(builtinPluginsRoot) : null;

  const host = createPluginRuntimeHost({
    fork: spec => utilityProcess.fork(spec.modulePath, spec.args, spec.options),
    resolveDir: pluginId => resolvePluginDir(builtinRoot, pluginsRoot, pluginId).dir,
    onEvent: payload => {
      const win = typeof getWindow === 'function' ? getWindow() : null;
      if (!win || win.isDestroyed()) return;
      win.webContents.send(RUNTIME_EVENT_CHANNEL, payload);
    },
  });

  const handlers = {
    'plugins:runtime-start': (event, pluginId) => host.start(pluginId, event?.sender?.id),
    'plugins:runtime-stop': (_event, pluginId) => host.stop(pluginId),
    'plugins:runtime-call': (_event, request) => host.call(request?.pluginId, request?.method, request?.params),
    'plugins:runtime-status': (_event, pluginId) => host.status(pluginId),
    // 页面重载不销毁 webContents，渲染层得在 pagehide 时主动收自己名下的进程
    'plugins:runtime-stop-all': event => host.stopAll(event?.sender?.id),
  };

  for (const [channel, handler] of Object.entries(handlers)) {
    ipcMain.handle(channel, async (event, payload) => {
      if (!assertTrustedSender?.(event, channel)) return {ok: false, error: '来源未授权'};
      try {
        // 五个通道统一信封 `{ok, result}`：早先是把 handler 的返回值摊平进信封，
        // 于是 `runtime-call` 的 `{sessionId}` 被摊成 `{ok, sessionId}`，渲染层照 `result.result` 取就是 undefined
        // —— 终端「打不开、报 reading 'sessionId'」就是这么来的。
        return {ok: true, result: await handler(event, payload)};
      } catch (err) {
        return {ok: false, error: toErrorText(err)};
      }
    });
  }

  return {
    host,
    stop: pluginId => host.stop(pluginId),
    close() {
      host.stopAll();
      for (const channel of Object.keys(handlers)) ipcMain.removeHandler(channel);
    },
  };
}

module.exports = {
  MAX_RUNTIME_PROCESSES,
  RUNTIME_EVENT_CHANNEL,
  buildChildEnv,
  appendLog,
  createPluginRuntimeHost,
  registerPluginRuntime,
};
