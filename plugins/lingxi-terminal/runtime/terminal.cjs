/**
 * 终端插件的 node 侧：node-pty 驱动 + 宿主协议。
 *
 * <p>协议见 `frontend/electron/plugin-runtime.cjs` 头部：只认 `{t:'req'}` / `{t:'res'}` / `{t:'evt'}`。
 * 这里一个进程管多个 pty 会话（`sessionId`），因为「多开标签」迟早要来；当前 UI 只开一个。</p>
 *
 * <p>依赖从宿主给的 `LX_PLUGIN_DEPS` 解析：插件目录没有顶层 node_modules，
 * 直接 `require('node-pty')` 会解析到插件根再往上一路找，命中宿主的包就等于悄悄用别人的版本。</p>
 *
 * <p>node-pty 1.1.0 是 N-API + npm 包内自带 `prebuilds/`（win32-x64 的 conpty.dll 与 pty.node 都在里面），
 * 所以不需要 electron-rebuild，也不会在用户机器上编译。</p>
 */
const fs = require('node:fs');
const path = require('node:path');
const {createRequire} = require('node:module');
const {buildSpawnEnv, shellArgs} = require('./shellLaunch.cjs');

const depsRoot = process.env.LX_PLUGIN_DEPS || path.join(__dirname, '..', 'deps', 'node_modules');
const requireFromDeps = createRequire(path.join(depsRoot, 'noop.js'));

const IS_WIN = process.platform === 'win32';
/** 单个会话的输出不缓存：滚动历史在 xterm 侧，这里只做管道，别把内存当日志用。 */
const sessions = new Map();
let seq = 0;

function loadPty() {
  return requireFromDeps('node-pty');
}

function reply(id, ok, payload) {
  process.parentPort.postMessage(ok ? {t: 'res', id, ok: true, result: payload} : {t: 'res', id, ok: false, error: payload});
}

function emit(event, payload) {
  process.parentPort.postMessage({t: 'evt', event, payload});
}

/**
 * shell 三选一：只用**绝对路径**，不做 PATH 查找。
 *
 * <p>PATH 里可能有同名的 `pwsh.cmd` 甚至来路不明的可执行文件；终端是用户权限的入口，
 * 起错一个同名程序就是一次提权事故。找不到就老实报「未安装」。</p>
 */
function shellCandidates() {
  if (!IS_WIN) {
    const fallback = process.env.SHELL || '/bin/bash';
    return [{kind: 'bash', label: '默认 shell', path: fallback}];
  }
  const programFiles = process.env.ProgramFiles || 'C:\\Program Files';
  const systemRoot = process.env.SystemRoot || 'C:\\Windows';
  return [
    {kind: 'pwsh', label: 'PowerShell 7', path: path.join(programFiles, 'PowerShell', '7', 'pwsh.exe')},
    {kind: 'powershell', label: 'Windows PowerShell', path: path.join(systemRoot, 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe')},
    {kind: 'cmd', label: '命令提示符', path: process.env.COMSPEC || path.join(systemRoot, 'System32', 'cmd.exe')},
  ];
}

function listShells() {
  return shellCandidates().map(item => ({...item, available: fs.existsSync(item.path)}));
}

function resolveShell(kind) {
  const candidates = listShells();
  const wanted = candidates.find(item => item.kind === kind) ?? candidates[0];
  if (!wanted) throw new Error('本机没有可用的 shell');
  if (!wanted.available) throw new Error(`找不到 ${wanted.label}：${wanted.path}`);
  return wanted;
}

function resolveSpawnCwd(requestedCwd) {
  if (typeof requestedCwd === 'string') {
    const trimmed = requestedCwd.trim();
    if (trimmed) {
      try {
        if (fs.statSync(trimmed).isDirectory()) return trimmed;
      } catch {
        // 工作区目录已被删除、尚未创建，或是容器内路径时回落默认目录，不能让终端起不来
      }
    }
  }
  return process.env.USERPROFILE || process.env.HOME || process.cwd();
}

function startSession(params) {
  const shell = resolveShell(typeof params.shell === 'string' ? params.shell : '');
  const pty = loadPty();
  const sessionId = `p${++seq}`;
  const child = pty.spawn(shell.path, shellArgs(shell.kind), {
    name: 'xterm-256color',
    cols: Number(params.cols) > 0 ? Number(params.cols) : 80,
    rows: Number(params.rows) > 0 ? Number(params.rows) : 24,
    cwd: resolveSpawnCwd(params.cwd),
    env: buildSpawnEnv(process.env),
    useConpty: true,
  });
  sessions.set(sessionId, child);
  child.onData(data => emit('pty.data', {sessionId, data}));
  child.onExit(evt => {
    sessions.delete(sessionId);
    // 进程自己退出后 conpty 的 socket 还挂着，不显式 kill 会一直留在本进程里：
    // 插件进程是长命的，开关几十次终端就是几十对泄漏的句柄。对已退出的会话 kill 是无害的。
    try {
      child.kill();
    } catch {
      // 已经彻底没了的会话
    }
    emit('pty.exit', {sessionId, exitCode: evt.exitCode, signal: evt.signal ?? null});
  });
  return {sessionId, shell: shell.kind, shellLabel: shell.label, shellPath: shell.path, pid: child.pid};
}

function requireSession(params) {
  const child = sessions.get(params.sessionId);
  if (!child) throw new Error('终端会话已结束，请重新打开');
  return child;
}

const handlers = {
  'shells.list': () => listShells(),
  'pty.spawn': params => startSession(params ?? {}),
  'pty.write': params => {
    requireSession(params).write(String(params.data ?? ''));
    return {ok: true};
  },
  'pty.resize': params => {
    const cols = Number(params.cols);
    const rows = Number(params.rows);
    if (cols > 0 && rows > 0) requireSession(params).resize(cols, rows);
    return {ok: true};
  },
  'pty.kill': params => {
    const child = sessions.get(params.sessionId);
    if (!child) return {ok: true};
    sessions.delete(params.sessionId);
    child.kill();
    return {ok: true};
  },
};

process.parentPort.on('message', event => {
  const msg = event.data;
  if (!msg || msg.t !== 'req') return;
  const handler = handlers[msg.method];
  if (!handler) {
    reply(msg.id, false, `未知方法：${msg.method}`);
    return;
  }
  try {
    reply(msg.id, true, handler(msg.params ?? {}));
  } catch (err) {
    reply(msg.id, false, err instanceof Error ? err.message : String(err));
  }
});

// 宿主进程退出时把 pty 一并收掉：Windows 不会因为父进程没了就带走 conpty 宿主
process.on('exit', () => {
  for (const child of sessions.values()) {
    try {
      child.kill();
    } catch {
      // 已经退出的会话
    }
  }
});

emit('ready', {pid: process.pid, shells: listShells()});
