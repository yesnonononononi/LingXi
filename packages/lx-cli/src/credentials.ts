/**
 * 同机设备凭证：`lx pair` 自助接入，其余命令用本机设备身份自举令牌（与桌面端 `src-tauri/src/identity.rs` 同一套握手）。
 *
 * <p>后端除 4 个匿名端点外统一 Bearer 鉴权、回环不豁免，所以 `lx acp` 也必须带凭证。
 * 设备身份与台账（`identity.json` / `backends.json`）可以来自两处：
 * CLI 自己用 `lx pair` 建立的那份（`~/.lingxi/lx/remote-identity`），
 * 或桌面端已经接入过的台账（`%APPDATA%\LingXi(-development)\remote-identity`）。
 * 按后端自报的 instanceId 认领本机设备，再用私钥签挑战换一张令牌；
 * 不回写桌面端的凭证缓存，也不把令牌落盘，避免与它们互相覆盖。</p>
 */
import {createPrivateKey, createPublicKey, generateKeyPairSync, sign} from 'node:crypto';
import {mkdir, readFile, writeFile} from 'node:fs/promises';
import {homedir, hostname} from 'node:os';
import {join} from 'node:path';

/** 后端 Result 信封：成功码是 1，失败文案在 errMsg。 */
interface ApiEnvelope<T> {
  code: number;
  data?: T;
  errMsg?: string;
}

interface StoredIdentity {
  version?: number;
  publicKey?: string;
  privateKey?: string;
  createdAt?: string;
}

interface BackendEntry {
  baseUrl?: string;
  alias?: string;
  instanceId?: string;
  fingerprint?: string;
  deviceId?: string;
  deviceName?: string;
  kind?: string;
  deviceFingerprint?: string;
  addedAt?: string;
}

interface StoredBackends {
  version?: number;
  entries?: BackendEntry[];
}

/** 后端 `/remote/bootstrap` 的接入结果（令牌不落盘，故不在此列）。 */
interface BootstrapResult {
  instanceId: string;
  fingerprint: string;
  deviceId: string;
  name: string;
  kind: string;
  deviceFingerprint?: string;
}

/** 接入完成后的摘要：给调用方展示，不包含任何秘密。 */
export interface PairedDevice {
  instanceId: string;
  deviceId: string;
  deviceName: string;
  kind: string;
  directory: string;
}

/** 握手签名载荷的固定前缀与形状，改这里等于换协议。 */
const AUTH_PAYLOAD_PREFIX = 'lingxi-auth-v1';
const REQUEST_TIMEOUT_MS = 5_000;

/** CLI 自己的身份目录：`lx pair` 写这里，不依赖桌面端是否装过。 */
function lxIdentityDir(): string {
  return join(homedir(), '.lingxi', 'lx', 'remote-identity');
}

/** 桌面端接入过的台账所在目录。 */
function desktopIdentityDirs(): string[] {
  const roots =
    process.platform === 'win32'
      ? [join(process.env.APPDATA ?? join(homedir(), 'AppData', 'Roaming'), 'LingXi'), join(process.env.APPDATA ?? join(homedir(), 'AppData', 'Roaming'), 'LingXi-development')]
      : [join(homedir(), '.config', 'LingXi'), join(homedir(), '.config', 'LingXi-development')];
  return roots.map((root) => join(root, 'remote-identity'));
}

/**
 * 身份目录的搜索顺序：`LINGXI_REMOTE_IDENTITY_DIR` 覆盖 > CLI 自己那份 > 桌面端两份。
 * `lx pair` 也写到首位目录，因此接入后自举只读自己那份。
 */
export function identityDirs(): string[] {
  const override = process.env.LINGXI_REMOTE_IDENTITY_DIR?.trim();
  if (override) return [override];
  return [lxIdentityDir(), ...desktopIdentityDirs()];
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
      throw new Error('后端身份已变化（实例标识一致但签署指纹不符），请重新接入该后端（lx pair --code <接入码>）');
    }
    const identity = await readJson<StoredIdentity>(join(dir, 'identity.json'));
    if (!identity?.privateKey) throw new Error(`设备身份文件缺少私钥: ${dir}`);
    return {privateKey: identity.privateKey, deviceId: entry.deviceId};
  }
  throw new Error('本机还没有接入这台后端：先执行 lx pair --code <接入码>（或在桌面端设置 → 远程接入里接入一次）');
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

/** 确保首位身份目录里有一把设备私钥：已有就复用，没有就现生成一把（不覆盖已有身份）。 */
async function ensureIdentity(directory: string): Promise<{publicKey: string; privateKey: string}> {
  const path = join(directory, 'identity.json');
  const existing = await readJson<StoredIdentity>(path);
  if (existing?.privateKey) {
    // 旧台账只存了私钥：公钥可从不落盘的私钥重新导出，不必重新生成身份。
    // 注意私钥 KeyObject 不能直接 export 成 spki，得先 createPublicKey 取公钥对象。
    const publicKey =
      existing.publicKey ??
      createPublicKey(createPrivateKey({key: Buffer.from(existing.privateKey, 'base64'), format: 'der', type: 'pkcs8'}))
        .export({type: 'spki', format: 'der'})
        .toString('base64');
    return {publicKey, privateKey: existing.privateKey};
  }
  const pair = generateKeyPairSync('ed25519');
  const identity: StoredIdentity = {
    version: 1,
    publicKey: pair.publicKey.export({type: 'spki', format: 'der'}).toString('base64'),
    privateKey: pair.privateKey.export({type: 'pkcs8', format: 'der'}).toString('base64'),
    createdAt: new Date().toISOString(),
  };
  await mkdir(directory, {recursive: true});
  await writeFile(path, `${JSON.stringify(identity, null, 2)}\n`, 'utf8');
  return {publicKey: identity.publicKey as string, privateKey: identity.privateKey as string};
}

/** 台账写入：按实例标识归并，同一后端只留最新一条（重新接入即替换）。 */
async function saveBackendEntry(directory: string, entry: BackendEntry): Promise<void> {
  const path = join(directory, 'backends.json');
  const stored = await readJson<StoredBackends>(path);
  const entries = (stored?.entries ?? []).filter((candidate) => candidate.instanceId !== entry.instanceId);
  entries.push(entry);
  await mkdir(directory, {recursive: true});
  await writeFile(path, `${JSON.stringify({version: 1, entries}, null, 2)}\n`, 'utf8');
}

/**
 * 用一次性接入码把本机接入这台后端。
 *
 * <p>设备身份与台账都落在 CLI 自己的目录（环境变量覆盖
 * {@code LINGXI_REMOTE_IDENTITY_DIR} 时落那里），因此不依赖桌面端装没装过；
 * 接入拿到的令牌只用于当场校验，不落盘 —— 以后每次用私钥握手现换。</p>
 *
 * @param baseUrl 后端基址
 * @param code    服务端展示的 6 位接入码
 * @param options 设备展示名（默认本机主机名）与设备类型（默认 DESKTOP）
 */
export async function pairDevice(
  baseUrl: string,
  code: string,
  options?: {deviceName?: string; kind?: string},
): Promise<PairedDevice> {
  const accessCode = code.trim();
  if (!accessCode) throw new Error('接入码不能为空');
  const base = baseUrl.replace(/\/+$/, '');
  const directory = identityDirs()[0];
  const identity = await ensureIdentity(directory);
  const issued = await call<BootstrapResult>(`${base}/remote/bootstrap`, {
    code: accessCode,
    deviceName: options?.deviceName?.trim() || hostname(),
    kind: (options?.kind?.trim() || 'DESKTOP').toUpperCase(),
    publicKey: identity.publicKey,
  });
  await saveBackendEntry(directory, {
    baseUrl: base,
    alias: issued.name,
    instanceId: issued.instanceId,
    fingerprint: issued.fingerprint,
    deviceId: issued.deviceId,
    deviceName: issued.name,
    kind: issued.kind,
    deviceFingerprint: issued.deviceFingerprint,
    addedAt: new Date().toISOString(),
  });
  return {
    instanceId: issued.instanceId,
    deviceId: issued.deviceId,
    deviceName: issued.name,
    kind: issued.kind,
    directory,
  };
}
