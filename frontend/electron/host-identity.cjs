/**
 * 机器身份：判断「当前后端是不是就跑在这台机器上」。
 *
 * <p>IP、回环地址、端口、hostname 全是启发式 —— 隧道把远端后端映射到 localhost 时一起判错，
 * 于是文件选择器给出客户端路径、预览去读客户端磁盘，而后端在另一台机器上。
 * 唯一可靠的事实是两端各自算出同一个操作系统实例标识，相等即同机。</p>
 *
 * <p>算法与后端 `com.summit.dp.shared.host.HostIdentity` 必须逐字一致：原始值 trim → SHA-256 →
 * 前 16 位小写十六进制。任一侧改了归一化，本机用户就会静默掉进云端模式（功能可用但要多点几次），
 * 所以 `tests/hostIdentity.test.cjs` 用固定向量锁住两边。</p>
 */

const crypto = require('crypto');
const fs = require('fs');
const {execFile} = require('child_process');

/**
 * 后端身份的缓存窗口。
 *
 * <p>一次目录浏览会连着打十几次预览/目录树请求，同一 origin 反复问后端是浪费；
 * 但也不能缓存太久：把本机后端停掉、再用隧道把远端映射到同一个 localhost:端口后，
 * 缓存里那条「同机」结论就是错的，而它会让预览去读客户端磁盘。30 秒既盖住一次浏览的连击，
 * 又把误判窗口压到很短一段。</p>
 */
const BACKEND_HOST_ID_TTL_MS = 30 * 1000;
/** 与后端一致：只暴露哈希前缀，不把原始机器 GUID 送到网线上。 */
const EXPOSED_HEX_LENGTH = 16;
const COMMAND_TIMEOUT_MS = 5000;

/** 本机标识只算一次；null 也缓存（取不到就别每轮去 spawn 系统命令）。 */
let localIdPromise = null;
/** baseUrl origin → {hostId, at} */
const backendCache = new Map();

/**
 * 原始机器标识的哈希前缀。
 *
 * @param {string} raw 原始标识
 * @returns {string} 16 位小写十六进制
 */
function fingerprint(raw) {
  return crypto.createHash('sha256').update(String(raw).trim(), 'utf8').digest('hex').slice(0, EXPOSED_HEX_LENGTH);
}

/**
 * 本机标识。
 *
 * @returns {Promise<string|null>} 取不到时为 null（调用方按云端模式处理）
 */
async function localHostId() {
  if (!localIdPromise) {
    localIdPromise = (async () => {
      const raw = await rawMachineId();
      return raw && raw.trim() ? fingerprint(raw) : null;
    })();
  }
  return localIdPromise;
}

/**
 * 后端标识。
 *
 * @param {string} baseUrl 后端地址
 * @returns {Promise<string|null>} 后端声称的机器标识；旧后端没有该字段时为 null
 */
async function backendHostId(baseUrl) {
  const origin = normalizeOrigin(baseUrl);
  const cached = backendCache.get(origin);
  if (cached && Date.now() - cached.at < BACKEND_HOST_ID_TTL_MS) {
    return cached.hostId;
  }
  const response = await fetch(`${origin}/remote/identity`, {
    signal: AbortSignal.timeout(COMMAND_TIMEOUT_MS),
    redirect: 'error',
  });
  if (!response.ok) {
    throw new Error(`后端身份不可用（HTTP ${response.status}）`);
  }
  const payload = await response.json();
  const hostId = payload && payload.data ? payload.data.hostId ?? null : null;
  backendCache.set(origin, {hostId, at: Date.now()});
  return hostId;
}

/**
 * 当前后端是否运行在本机。
 *
 * <p>取不到任何一侧的标识一律按「不是本机」处理：宁可让用户用云端模式浏览一遍，
 * 也不能把客户端路径当成后端路径登记下去 —— 后者要到执行时才炸。</p>
 *
 * @param {string} baseUrl 后端地址
 * @returns {Promise<boolean>}
 */
async function isLocalBackend(baseUrl) {
  try {
    const [local, remote] = await Promise.all([localHostId(), backendHostId(baseUrl)]);
    return Boolean(local && remote && local === remote);
  } catch {
    return false;
  }
}

/** 清空后端身份缓存（测试与切换后端地址时用）。 */
function clearBackendCache() {
  backendCache.clear();
}

async function rawMachineId() {
  if (process.platform === 'win32') {
    return windowsMachineGuid();
  }
  if (process.platform === 'darwin') {
    return macPlatformUuid();
  }
  return linuxMachineId();
}

async function windowsMachineGuid() {
  const output = await run('reg', ['query', 'HKLM\\SOFTWARE\\Microsoft\\Cryptography', '/v', 'MachineGuid']);
  if (!output) {
    return null;
  }
  for (const line of output.split(/\r?\n/)) {
    const trimmed = line.trim();
    if (!trimmed.startsWith('MachineGuid')) {
      continue;
    }
    const index = trimmed.lastIndexOf('REG_SZ');
    if (index < 0) {
      continue;
    }
    const value = trimmed.slice(index + 'REG_SZ'.length).trim();
    if (value) {
      return value;
    }
  }
  return null;
}

async function linuxMachineId() {
  for (const candidate of ['/etc/machine-id', '/var/lib/dbus/machine-id']) {
    try {
      const value = fs.readFileSync(candidate, 'utf8').trim();
      if (value) {
        return value;
      }
    } catch {
      // 文件不存在或不可读：换下一个候选
    }
  }
  return null;
}

async function macPlatformUuid() {
  const output = await run('ioreg', ['-rd1', '-c', 'IOPlatformExpertDevice']);
  // 与后端 extractPlatformUuid 同一条规则：输出是 "IOPlatformUUID" = "..."，
  // 按键名下标取引号会把中间的 = 当成取值，两侧于是永远算不到一起。
  const matched = output && output.match(/"IOPlatformUUID"\s*=\s*"([^"]+)"/);
  const value = matched ? matched[1].trim() : '';
  return value || null;
}

function run(file, args) {
  return new Promise((resolve) => {
    execFile(file, args, {windowsHide: true, timeout: COMMAND_TIMEOUT_MS}, (error, stdout) => {
      resolve(error ? null : stdout);
    });
  });
}

/** baseUrl → origin，顺带挡掉不带协议的输入（fetch 会把它当相对路径）。 */
function normalizeOrigin(baseUrl) {
  const url = new URL(String(baseUrl || ''));
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw new Error('后端地址必须是 http/https');
  }
  return url.origin;
}

module.exports = {isLocalBackend, localHostId, backendHostId, clearBackendCache, fingerprint};
