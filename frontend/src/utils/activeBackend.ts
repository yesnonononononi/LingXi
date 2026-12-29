/**
 * 当前正在使用的后端是「哪一台」：以实例标识（instanceId）为准，地址只作兜底。
 *
 * <p>地址会随隧道重开换本地端口，端口还会被别的隧道复用，拿地址当联结键会把当前后端认到另一台机器上；
 * 实例标识不会变。身份只在运行时解析、不落 localStorage：它必须来自事实，而不是上次写下的快照。</p>
 */
import {shallowRef} from 'vue';
import {isOk} from './api';
import {resolveBackendOrigin} from './apiConfig';
import type {RemoteBackendEntry} from './platform';

const IDENTITY_PROBE_TIMEOUT_MS = 3_000;

/** 当前后端的实例标识；尚未解析出来时为 null。 */
const activeInstanceId = shallowRef<string | null>(null);

function normalize(url: string): string {
  return url.trim().replace(/\/+$/, '');
}

/** 当前后端的实例标识（同步读；模板与匹配逻辑直接调用，未解析时为 null）。 */
export function peekActiveBackendInstanceId(): string | null {
  return activeInstanceId.value;
}

/** 丢弃已解析出的身份：删掉正在用的那条后端记录后它就不再成立。 */
export function clearActiveBackendInstanceId(): void {
  activeInstanceId.value = null;
}

/**
 * 确认当前后端是已知后端里的哪一台：先按当前地址在清单里命中；
 * 地址没命中（端口换了、台账还没跟上）时问一次后端自己的身份。
 */
export async function refreshActiveBackendInstanceId(
  entries: readonly RemoteBackendEntry[],
  currentBaseUrl = resolveBackendOrigin(),
): Promise<string | null> {
  const current = normalize(currentBaseUrl);
  const matched = entries.find(entry => normalize(entry.baseUrl) === current);
  const identity = matched ? matched.instanceId : await probeRemoteInstanceId(currentBaseUrl);
  activeInstanceId.value = identity;
  return identity;
}

/**
 * 问一次后端自身的实例标识（`/remote/identity` 是匿名端点）：地址还没记进台账时也能认出这是哪台。
 *
 * <p>拿不到（不可达、超时、响应异常）返回 null，由调用方退回按地址匹配。</p>
 */
export async function probeRemoteInstanceId(baseUrl: string): Promise<string | null> {
  const base = normalize(baseUrl);
  if (!base) return null;
  try {
    const response = await fetch(`${base}/remote/identity`, {
      cache: 'no-store',
      signal: AbortSignal.timeout(IDENTITY_PROBE_TIMEOUT_MS),
    });
    if (!response.ok) return null;
    const envelope = (await response.json()) as {code?: number; data?: {instanceId?: string}};
    if (!isOk(envelope.code)) return null;
    return envelope.data?.instanceId?.trim() || null;
  } catch {
    return null;
  }
}
