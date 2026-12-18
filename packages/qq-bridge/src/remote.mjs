import { createPrivateKey, generateKeyPairSync, sign } from 'node:crypto';

/** 握手原文前缀：与 docs/remote-access-mechanism.md §3.1 是同一协议。 */
export const HANDSHAKE_PREFIX = 'lingxi-auth-v1';

/** 令牌到期前 60 秒就开始换新的，避免请求正好踩在过期边缘。 */
const REFRESH_SKEW_MS = 60_000;

/** 设备身份：Ed25519 密钥对，公钥按后端口径编码为 X.509 DER 的 Base64（不是 PEM）。 */
export function createIdentity() {
  const { publicKey, privateKey } = generateKeyPairSync('ed25519');
  return {
    publicKey: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    privateKey: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64'),
  };
}

/** 签名原文：四行顺序固定，漏一行或被后端拼错都换不到令牌。 */
export function handshakeText({ instanceId, fingerprint, deviceId, challenge }) {
  return [HANDSHAKE_PREFIX, instanceId, fingerprint, deviceId, challenge].join('\n');
}

export function signText(identity, text) {
  const key = createPrivateKey({
    key: Buffer.from(identity.privateKey, 'base64'),
    format: 'der',
    type: 'pkcs8',
  });
  return sign(null, Buffer.from(text, 'utf8'), key).toString('base64');
}

/**
 * 远程接入：一张设备令牌的生死。
 *
 * <p>后端身份钉在 pinned.json 里（known_hosts 语义）：指纹或 instanceId 变了就停手，
 * 不自动重连 —— 客户端分不清「我重建了密钥」和「链路上有人在冒充」。
 * 令牌只放内存，过期就用私钥重新换一张（后端没有 refresh 端点）。</p>
 */
export class RemoteAccess {
  #token = null;
  #expiresAt = 0;

  constructor({ baseUrl, state, deviceName, pairingCode, fetchImpl = fetch }) {
    this.baseUrl = baseUrl;
    this.state = state;
    this.deviceName = deviceName;
    this.pairingCode = pairingCode;
    this.fetchImpl = fetchImpl;
  }

  invalidate() {
    this.#token = null;
    this.#expiresAt = 0;
  }

  async token() {
    if (this.#token && Date.now() < this.#expiresAt - REFRESH_SKEW_MS) return this.#token;
    await this.#handshake();
    return this.#token;
  }

  async #handshake() {
    const backend = await this.#anonymous('GET', '/remote/identity');
    const pinned = this.state.loadPinned();

    if (pinned.instanceId && pinned.instanceId !== backend.instanceId) {
      throw new Error('后端身份已变化（instanceId 不一致），拒绝继续；确认后端重装后删除 pinned.json 重新配对');
    }
    if (pinned.fingerprint && pinned.fingerprint !== backend.fingerprint) {
      throw new Error('后端签署密钥指纹已变化，拒绝继续；确认后端重装后删除 pinned.json 重新配对');
    }

    if (!pinned.deviceId) {
      return this.#bootstrap();
    }
    return this.#refresh(pinned);
  }

  async #bootstrap() {
    if (!this.pairingCode) {
      throw new Error('首次接入需要 lingxi.pairingCode：到桌面端「远程接入」生成 6 位码，填进配置再启动');
    }
    const identity = this.#identity();
    const boot = await this.#anonymous('POST', '/remote/bootstrap', {
      code: this.pairingCode,
      deviceName: this.deviceName,
      kind: 'MOBILE',
      publicKey: identity.publicKey,
    });
    this.state.savePinned({
      instanceId: boot.instanceId,
      fingerprint: boot.fingerprint,
      deviceId: boot.deviceId,
      name: boot.name,
      kind: boot.kind,
    });
    this.#setToken(boot.token, boot.expiresInSeconds);
  }

  async #refresh(pinned) {
    const issued = await this.#anonymous('POST', '/remote/auth/challenge', { deviceId: pinned.deviceId });
    const signature = signText(this.#identity(), handshakeText({
      instanceId: pinned.instanceId,
      fingerprint: pinned.fingerprint,
      deviceId: pinned.deviceId,
      challenge: issued.challenge,
    }));
    const fresh = await this.#anonymous('POST', '/remote/auth/token', {
      deviceId: pinned.deviceId,
      challenge: issued.challenge,
      signature,
    });
    this.#setToken(fresh.token, fresh.expiresInSeconds);
  }

  #identity() {
    const existing = this.state.loadIdentity();
    if (existing) return existing;
    const created = createIdentity();
    this.state.saveIdentity(created);
    return created;
  }

  #setToken(token, expiresInSeconds) {
    this.#token = token;
    this.#expiresAt = Date.now() + Number(expiresInSeconds) * 1000;
  }

  async #anonymous(method, path, json) {
    const headers = {};
    if (json !== undefined) headers['Content-Type'] = 'application/json';
    const res = await this.fetchImpl(`${this.baseUrl}${path}`, {
      method,
      headers,
      body: json === undefined ? undefined : JSON.stringify(json),
    });
    const payload = await res.json();
    if (payload.code !== 1) throw new Error(`${method} ${path} 失败：${payload.errMsg ?? payload.code}`);
    return payload.data;
  }
}
