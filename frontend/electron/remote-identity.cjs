/**
 * 桌面端的远程接入身份（相当于 SSH 的 `~/.ssh/id_ed25519` + `config` + `known_hosts`）。
 *
 * <p><b>为什么密钥在客户端生成</b>：旧实现由后端签发一张长期 token 落到状态目录，读它即等于持有身份，
 * 泄露后只能靠换后端密钥全量作废。现在私钥只存在本机，后端只留公钥——泄露一张短期 token
 * 不会牵连别的后端，撤销也能精确到一行台账。</p>
 *
 * <p><b>目录结构</b>：</p>
 * <ul>
 *   <li>{@code identity.json}：本机唯一的 Ed25519 私钥，所有后端共用（后端用 deviceId 区分身份，
 *       不需要每台后端一把密钥）。</li>
 *   <li>{@code backends.json}：已知后端清单，按 instanceId 记后端指纹与设备标识。</li>
 *   <li>{@code tokens/<instanceId>.json}：每台后端一份短期凭证，互不混用。</li>
 * </ul>
 *
 * <p><b>指纹不符就拒绝</b>：同一地址换出不同的 instanceId 或签署密钥指纹，说明这里已经不是当初那台
 * 后端（被重建，或被冒充）。客户端无法区分两者，因此只报 {@code IDENTITY_CHANGED} 交给用户决断，
 * 绝不自动连过去。</p>
 */

const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const IDENTITY_FILE = 'identity.json';
const BACKENDS_FILE = 'backends.json';
const TOKEN_DIR = 'tokens';
/** 提前续期的余量：令牌还没过期就换掉，避免请求正好卡在过期瞬间。 */
const RENEW_MARGIN_MS = 60 * 1000;
/** 本机后端状态目录下的接入码文件名（后端 `lingxi.remote.state-directory` 的缺省位置）。 */
const LOCAL_BOOTSTRAP_CODE = path.join('.lingxi', 'remote', 'bootstrap-code');
const LOOPBACK_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]', '::1']);

/** 带机器可读 code 的错误：渲染层据此区分「该提示接入」还是「该提示后端变了」。 */
function failure(code, message) {
  const error = new Error(message);
  error.code = code;
  return error;
}

function normalizeBase(raw) {
  let url;
  try {
    url = new URL(String(raw ?? '').trim());
  } catch {
    throw failure('INVALID_URL', '后端地址不是合法的 URL');
  }
  if (url.protocol !== 'http:' && url.protocol !== 'https:') {
    throw failure('INVALID_URL', '后端地址必须是 http 或 https');
  }
  // 只取 origin：后端没有 context path，带路径的地址一律按同源处理。
  return url.origin;
}

/**
 * 创建远程接入模块。
 *
 * @param {object} options
 * @param {string} options.dir 本模块的全部状态文件所在目录（`userData/remote-identity`）
 * @param {string} [options.localBootstrapCodePath] 本机启动接入码路径；开发态与安装版状态目录隔离，由宿主显式传入
 * @param {typeof fetch} [options.fetchImpl] 便于测试注入
 */
function createRemoteIdentity({ dir, homeDir = os.homedir(), localBootstrapCodePath, fetchImpl } = {}) {
  if (!dir) {
    throw new Error('远程接入身份模块需要状态目录');
  }
  const doFetch = fetchImpl || fetch;
  const bootstrapCodePath = localBootstrapCodePath || path.join(homeDir, LOCAL_BOOTSTRAP_CODE);

  const identityPath = () => path.join(dir, IDENTITY_FILE);
  const backendsPath = () => path.join(dir, BACKENDS_FILE);
  const tokenPath = (instanceId) => path.join(dir, TOKEN_DIR, `${instanceId}.json`);

  function readJson(file, fallback) {
    try {
      return JSON.parse(fs.readFileSync(file, 'utf8'));
    } catch {
      return fallback;
    }
  }

  function writeJson(file, value) {
    fs.mkdirSync(path.dirname(file), { recursive: true });
    const temp = `${file}.${process.pid}.tmp`;
    fs.writeFileSync(temp, JSON.stringify(value, null, 2), { encoding: 'utf8', mode: 0o600 });
    fs.renameSync(temp, file);
  }

  let identityCache = null;

  /** 本机身份密钥对；首次调用时生成并落盘。 */
  function identity() {
    if (identityCache) {
      return identityCache;
    }
    const stored = readJson(identityPath(), null);
    if (stored?.privateKey && stored?.publicKey) {
      identityCache = stored;
      return identityCache;
    }
    const {publicKey, privateKey} = crypto.generateKeyPairSync('ed25519');
    const created = {
      version: 1,
      publicKey: publicKey.export({type: 'spki', format: 'der'}).toString('base64'),
      privateKey: privateKey.export({type: 'pkcs8', format: 'der'}).toString('base64'),
      createdAt: new Date().toISOString(),
    };
    writeJson(identityPath(), created);
    identityCache = created;
    return created;
  }

  function privateKeyObject() {
    const stored = identity();
    return crypto.createPrivateKey({
      key: Buffer.from(stored.privateKey, 'base64'),
      format: 'der',
      type: 'pkcs8',
    });
  }

  /** 本机设备公钥指纹，仅供界面展示与排错。 */
  function deviceFingerprint() {
    const digest = crypto.createHash('sha256').update(Buffer.from(identity().publicKey, 'base64')).digest();
    return `SHA256:${digest.toString('base64url')}`;
  }

  function readBackends() {
    const state = readJson(backendsPath(), null);
    return Array.isArray(state?.entries) ? state.entries : [];
  }

  function writeBackends(entries) {
    writeJson(backendsPath(), {version: 1, entries});
  }

  function findEntry(baseUrl) {
    const base = normalizeBase(baseUrl);
    return readBackends().find((entry) => entry.baseUrl === base) || null;
  }

  function readToken(instanceId) {
    const stored = readJson(tokenPath(instanceId), null);
    if (!stored?.token || !stored?.expiresAt) {
      return null;
    }
    const remaining = Date.parse(stored.expiresAt) - Date.now();
    return remaining > RENEW_MARGIN_MS ? stored : null;
  }

  function writeToken(instanceId, token, expiresInSeconds) {
    const expiresAt = new Date(Date.now() + Math.max(1, Number(expiresInSeconds) || 0) * 1000).toISOString();
    writeJson(tokenPath(instanceId), {token, expiresAt});
  }

  /**
   * 发一个后端请求并解包 {@code Result}。
   *
   * <p>成功码固定为 1（后端 {@code Result.success} 的常量）；其余按业务失败处理，
   * 优先使用后端的中文 errMsg，没有则给一句通用文案。</p>
   */
  async function callJson(url, {method = 'GET', body} = {}) {
    let response;
    try {
      response = await doFetch(url, {
        method,
        signal: AbortSignal.timeout(15000),
        redirect: 'error',
        ...(body ? {headers: {'Content-Type': 'application/json'}, body: JSON.stringify(body)} : {}),
      });
    } catch (error) {
      throw failure('BACKEND_UNREACHABLE', `无法连接后端：${error?.message || error}`);
    }
    let payload = null;
    try {
      payload = await response.json();
    } catch {
      payload = null;
    }
    if (!response.ok) {
      throw failure('BACKEND_REJECTED',
        (payload && payload.errMsg) || `后端拒绝请求（HTTP ${response.status}）`);
    }
    if (!payload || Number(payload.code) !== 1) {
      throw failure('BACKEND_REJECTED', (payload && payload.errMsg) || '后端返回失败');
    }
    return payload.data;
  }

  /**
   * 核对后端身份，任何一项不符都拒绝继续。
   *
   * @returns 后端的 {instanceId, fingerprint}
   */
  async function verifyBackend(base, expected) {
    const remote = await callJson(`${base}/remote/identity`);
    if (!expected) {
      return remote;
    }
    if (remote.instanceId !== expected.instanceId || remote.fingerprint !== expected.fingerprint) {
      throw failure('IDENTITY_CHANGED',
        '后端身份已变化（实例标识或签署密钥指纹不符），可能是后端被重建，也可能是有人在冒充。'
        + '确认无误后请删除该后端的记录并重新接入。');
    }
    return remote;
  }

  /**
   * 读本机后端的启动接入码。
   *
   * <p>能读到它就是本机用户的证据：后端把码写成 0600，落在用户 profile 下，
   * 这条路径的信任根是文件系统权限，不是「来源是回环」。所以它不构成鉴权豁免 ——
   * 鉴权依旧由后端裁决，客户端只是知道去哪里拿接入券。</p>
   */
  function readLocalBootstrapCode() {
    try {
      return fs.readFileSync(bootstrapCodePath, 'utf8').trim() || null;
    } catch {
      return null;
    }
  }

  function isLoopback(base) {
    try {
      return LOOPBACK_HOSTS.has(new URL(base).hostname);
    } catch {
      return false;
    }
  }

  /** 缓存中的凭证（同步取值）：没有、已过期或尚未接入都返回 null。 */
  function tokenFor(baseUrl) {
    const entry = findEntry(baseUrl);
    return entry ? readToken(entry.instanceId)?.token ?? null : null;
  }

  /**
   * 确保当前后端有一张可用凭证：先核对身份，再用设备私钥对一次性挑战串签名换新令牌。
   *
   * @throws 未接入时为 {@code NOT_PAIRED}，后端身份变化时为 {@code IDENTITY_CHANGED}
   */
  async function ensureToken(baseUrl) {
    const base = normalizeBase(baseUrl);
    let entry = findEntry(base);
    if (!entry) {
      // 本机后端与桌面端属于同一个 OS 用户：读得到状态目录就能拿到接入码，
      // 因此首次启动自动完成接入，不需要用户手抄一串数字。
      const localCode = isLoopback(base) ? readLocalBootstrapCode() : null;
      if (!localCode) {
        throw failure('NOT_PAIRED', '当前后端尚未接入，请先用接入码完成接入');
      }
      entry = await bootstrap({baseUrl: base, code: localCode, deviceName: '本机桌面端', kind: 'DESKTOP'});
      return readToken(entry.instanceId)?.token ?? null;
    }
    const cached = readToken(entry.instanceId);
    if (cached) {
      return cached.token;
    }
    await verifyBackend(base, entry);
    const challenge = await callJson(`${base}/remote/auth/challenge`, {
      method: 'POST',
      body: {deviceId: entry.deviceId},
    });
    // 签名原文由本端组装，不接受服务端给的任意文本：域前缀 + 后端身份 + 设备标识 + 挑战串。
    // 后端身份取自刚核对过的记录，因此恶意后端既无法拿到一份能中继给别家的签名，
    // 也无法把本机当成「对任意文本签名」的预言机。格式与后端 RemoteKeys.handshakePayload 严格一致。
    const payload = `lingxi-auth-v1\n${entry.instanceId}\n${entry.fingerprint}\n${entry.deviceId}\n${challenge.challenge}`;
    const signature = crypto
      .sign(null, Buffer.from(payload, 'utf8'), privateKeyObject())
      .toString('base64');
    const token = await callJson(`${base}/remote/auth/token`, {
      method: 'POST',
      body: {deviceId: entry.deviceId, challenge: challenge.challenge, signature},
    });
    writeToken(entry.instanceId, token.token, token.expiresInSeconds);
    return token.token;
  }

  /**
   * 用一次性接入码接入一台后端。
   *
   * @param {object} request
   * @param {string} request.baseUrl   后端地址
   * @param {string} request.code      服务端展示的 6 位接入码
   * @param {string} [request.deviceName] 本机在这台后端上的展示名
   * @param {string} [request.kind]     DESKTOP / MOBILE
   * @returns 登记后的后端记录
   */
  async function bootstrap({baseUrl, code, deviceName, kind} = {}) {
    const base = normalizeBase(baseUrl);
    const remote = await verifyBackend(base, findEntry(base));
    const result = await callJson(`${base}/remote/bootstrap`, {
      method: 'POST',
      body: {
        code: String(code ?? '').trim(),
        deviceName: deviceName || base,
        kind: kind || 'DESKTOP',
        publicKey: identity().publicKey,
      },
    });
    const entry = {
      baseUrl: base,
      alias: deviceName || base,
      instanceId: result.instanceId,
      fingerprint: result.fingerprint,
      deviceId: result.deviceId,
      deviceName: result.name,
      kind: result.kind,
      deviceFingerprint: result.deviceFingerprint,
      addedAt: new Date().toISOString(),
    };
    const others = readBackends().filter((item) => item.baseUrl !== base);
    writeBackends([...others, entry]);
    writeToken(entry.instanceId, result.token, result.expiresInSeconds);
    return entry;
  }

  /** 已知后端清单；{@code hasToken} 表示此刻手上有可用凭证。 */
  function list() {
    return readBackends().map((entry) => ({...entry, hasToken: Boolean(readToken(entry.instanceId))}));
  }

  /** 删掉一台后端的记录与凭证；用户看到「后端身份已变化」后靠它重来。 */
  function remove(instanceId) {
    const remaining = readBackends().filter((entry) => entry.instanceId !== instanceId);
    writeBackends(remaining);
    try {
      fs.rmSync(tokenPath(instanceId), {force: true});
    } catch {
      // 令牌文件删不掉不影响结论：记录已移除，后续不会再用它。
    }
    return remaining.length;
  }

  return {
    deviceFingerprint,
    tokenFor,
    ensureToken,
    bootstrap,
    list,
    remove,
  };
}

module.exports = {createRemoteIdentity};
