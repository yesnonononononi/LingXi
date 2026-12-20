/**
 * 同机设备凭证自举（与桌面端 `src-tauri/src/identity.rs` 同一套握手）。
 *
 * <p>后端除 4 个匿名端点外统一 Bearer 鉴权、回环不豁免，所以 `lx acp` 也必须带凭证。
 * 桌面端已经把这台机器的设备身份记在 `%APPDATA%\LingXi(-development)\remote-identity`：
 * `identity.json` 是设备私钥，`backends.json` 是它接入过的后端台账（含 deviceId）。
 * 这里只读这两份文件，按后端自报的 instanceId 认领本机设备，再用私钥签挑战换一张令牌；
 * 不回写桌面端的凭证缓存，避免与它互相覆盖。
 */
import {createPrivateKey, sign} from 'node:crypto';
import {readFile} from 'node:fs/promises';
import {homedir} from 'node:os';
import {join} from 'node:path';

/** 后端 Result 信封：成功码是 1，失败文案在 errMsg。 */
interface ApiEnvelope<T> {
  code: number;
  data?: T;
  errMsg?: string;
}

interface StoredIdentity {
  privateKey?: string;
}

interface BackendEntry {
  instanceId?: string;
  fingerprint?: string;
  deviceId?: string;
}

interface StoredBackends {
  entries?: BackendEntry[];
}

/** 握手签名载荷的固定前缀与形状，改这里等于换协议。 */
const AUTH_PAYLOAD_PREFIX = 'lingxi-auth-v1';
const REQUEST_TIMEOUT_MS = 5_000;

function identityDirs(): string[] {
  const override = process.env.LINGXI_REMOTE_IDENTITY_DIR?.trim();
  if (override) return [override];
  const roots =
    process.platform === 'win32'
      ? [join(process.env.APPDATA ?? join(homedir(), 'AppData', 'Roaming'), 'LingXi'), join(process.env.APPDATA ?? join(homedir(), 'AppData', 'Roaming'), 'LingXi-development')]
      : [join(homedir(), '.config', 'LingXi'), join(homedir(), '.config', 'LingXi-development')];
  return roots.map((root) => join(root, 'remote-identity'));
}

async function readJson<T>(path: string): Promise<T | null> {
  try {
    return JSON.parse(await readFile(path, 'utf8')) as T;
  } catch {
    return null;
  }
}

async function call<T>(url: string, body?: unknown): Promise<T> {
  const res = await fetch(url, {
    method: body === undefined ? 'GET' : 'POST',
    headers: body === undefined ? undefined : {'Content-Type': 'application/json'},
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
  });
  const envelope = (await res.json().catch(() => null)) as ApiEnvelope<T> | null;
  if (!res.ok || envelope === null || envelope.code !== 1 || envelope.data === undefined) {
    const reason = envelope?.errMsg ?? `HTTP ${res.status}`;
    throw new Error(`${new URL(url).pathname} 失败: ${reason}`);
  }
  return envelope.data;
}

/** 台账里认领本机设备：按实例标识匹配，指纹不一致直接拒绝（后端被重建或被冒充）。 */
async function findPairedDevice(instanceId: string, fingerprint: string): Promise<{privateKey: string; deviceId: string}> {
  for (const dir of identityDirs()) {
    const backends = await readJson<StoredBackends>(join(dir, 'backends.json'));
    const entry = backends?.entries?.find((candidate) => candidate.instanceId === instanceId);
    if (!entry?.deviceId) continue;
    if (entry.fingerprint && entry.fingerprint !== fingerprint) {
      throw new Error('后端身份已变化（实例标识一致但签署指纹不符），请先在桌面端重新接入该后端');
    }
    const identity = await readJson<StoredIdentity>(join(dir, 'identity.json'));
    if (!identity?.privateKey) throw new Error(`设备身份文件缺少私钥: ${dir}`);
    return {privateKey: identity.privateKey, deviceId: entry.deviceId};
  }
  throw new Error('本机还没有接入这台后端（桌面端设置 → 远程接入里先接入一次）');
}

/**
 * 取一张后端可用的访问令牌：显式入参优先，其次同机设备身份握手，都拿不到就不再带凭证。
 *
 * @param baseUrl 后端基址
 * @param explicitToken `--token` 或 `LINGXI_TOKEN`，非空即直接采用
 */
export async function resolveAccessToken(baseUrl: string, explicitToken?: string): Promise<string | undefined> {
  const explicit = explicitToken?.trim();
  if (explicit) return explicit;
  try {
    const base = baseUrl.replace(/\/+$/, '');
    const remote = await call<{instanceId: string; fingerprint: string}>(`${base}/remote/identity`);
    const device = await findPairedDevice(remote.instanceId, remote.fingerprint);
    const challenge = await call<{challenge: string}>(`${base}/remote/auth/challenge`, {deviceId: device.deviceId});
    const payload = [AUTH_PAYLOAD_PREFIX, remote.instanceId, remote.fingerprint, device.deviceId, challenge.challenge].join('\n');
    const signature = sign(null, Buffer.from(payload, 'utf8'), createPrivateKey({key: Buffer.from(device.privateKey, 'base64'), format: 'der', type: 'pkcs8'}));
    const issued = await call<{token: string}>(`${base}/remote/auth/token`, {
      deviceId: device.deviceId,
      challenge: challenge.challenge,
      signature: signature.toString('base64'),
    });
    return issued.token;
  } catch (err) {
    process.stderr.write(`[lx] 凭证自举失败: ${err instanceof Error ? err.message : String(err)}\n`);
    return undefined;
  }
}
