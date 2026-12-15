import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { resolve } from 'node:path';

/**
 * 读配置并归一化。
 *
 * <p>配置是人手写的，缺字段就应当立刻报错，而不是带着半份配置跑起来——尤其白名单为空：
 * 那会让桥「拒绝所有人」，表现出来却像是掉线。</p>
 */
export function loadConfig(filePath) {
  const raw = JSON.parse(readFileSync(filePath, 'utf8'));
  assertRequired(raw);

  return {
    lingxi: {
      baseUrl: String(raw.lingxi.baseUrl).replace(/\/+$/, ''),
      deviceName: raw.lingxi.deviceName ?? 'QQ桥',
      pairingCode: raw.lingxi.pairingCode ?? '',
    },
    onebot: {
      wsUrl: raw.onebot.wsUrl,
      accessToken: raw.onebot.accessToken ?? '',
      selfId: Number(raw.onebot.selfId),
    },
    access: {
      allowUsers: raw.access.allowUsers.map(Number),
      allowGroups: (raw.access.allowGroups ?? []).map(Number),
    },
    delivery: {
      maxChunkChars: raw.delivery?.maxChunkChars ?? 800,
      rateLimitPerMinute: raw.delivery?.rateLimitPerMinute ?? 20,
    },
    sessions: {
      defaultWorkspaceId: workspaceId(raw.sessions?.defaultWorkspaceId),
    },
    stateDir: resolve(expandHome(raw.stateDir ?? '~/.lingxi/qq-bridge')),
  };
}

function assertRequired(raw) {
  const missing = ['lingxi', 'onebot', 'access'].filter((key) => !raw[key]);
  if (missing.length > 0) throw new Error(`配置缺少字段: ${missing.join(', ')}`);
  if (!raw.lingxi.baseUrl) throw new Error('lingxi.baseUrl 不能为空');
  if (!raw.onebot.wsUrl) throw new Error('onebot.wsUrl 不能为空');
  if (!raw.onebot.selfId) throw new Error('onebot.selfId 不能为空（机器人自己的 QQ 号）');
  if (!Array.isArray(raw.access.allowUsers) || raw.access.allowUsers.length === 0) {
    throw new Error('access.allowUsers 不能为空：空白名单等于拒绝所有人，请显式填写你自己的 QQ 号');
  }
}

/**
 * 工作空间 id 是雪花 Long，超过了 JS 的安全整数（2^53-1）。
 *
 * <p>写成 JSON 数字会在 JSON.parse 那一步就被四舍五入成另一个 id，请求会落到一个不存在的
 * 工作空间上，报错根本看不出是精度丢的 —— 所以只接字符串，或恰好还在安全范围内的数字。</p>
 */
function workspaceId(value) {
  if (value == null) return null;
  if (typeof value === 'string') return value;
  if (Number.isSafeInteger(value)) return String(value);
  throw new Error('sessions.defaultWorkspaceId 必须写成字符串（雪花 id 超过 JS 安全整数，写数字会被静默改成另一个 id）');
}

function expandHome(path) {
  if (!path.startsWith('~')) return path;
  return resolve(homedir(), path.slice(1).replace(/^[\\/]/, ''));
}
