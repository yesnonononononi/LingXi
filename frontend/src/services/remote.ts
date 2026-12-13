import http from './interceptor';
import type {Result} from './types';

/**
 * 远程接入（配对与设备台账）的接口层。
 *
 * <p>只有电脑端用到的三个端点在这里；{@code POST /remote/pairing/exchange} 是给手机端用的，
 * 由手机自己的客户端实现，电脑端不引用。</p>
 */

/** 一次性配对码与手机可用的可达地址。 */
export interface RemotePairingCode {
  code: string;
  /** ISO 时间串：过期时刻。 */
  expiresAt: string;
  /** 手机可用的地址 host 形态：IPv6 已带方括号，直接拼 `:{port}` 就是合法 URL。 */
  addresses: string[];
  port: number;
}

/** 已登记的设备行。 */
export interface RemoteDevice {
  deviceId: string;
  name: string;
  /** DESKTOP / MOBILE。 */
  kind: string;
  /** 设备公钥指纹（`SHA256:...`）；旧台账行为空。 */
  fingerprint?: string | null;
  createdAt: string;
}

export const RemoteAccessAPI = {
  /** 生成一次性配对码（单次消费，默认 5 分钟有效）。 */
  createPairingCode(): Promise<Result<RemotePairingCode>> {
    return http.post<unknown, Result<RemotePairingCode>>('/remote/pairing/code');
  },

  /** 已登记设备列表，本机桌面端排第一。 */
  devices(): Promise<Result<RemoteDevice[]>> {
    return http.get<unknown, Result<RemoteDevice[]>>('/remote/pairing/devices');
  },

  /** 撤销设备：删掉台账行，该设备已签发的令牌立刻失效。不能撤销当前设备。 */
  revoke(deviceId: string): Promise<Result<void>> {
    return http.delete<unknown, Result<void>>(
      `/remote/pairing/devices/${encodeURIComponent(deviceId)}`);
  },
};
