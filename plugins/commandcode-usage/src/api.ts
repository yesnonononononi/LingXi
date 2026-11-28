/**
 * CommandCode 账号接口的数据层：读本机密钥、拉四个接口、折成面板要的一屏数据。
 *
 * <p>本文件不碰 Vue、不碰 DOM，纯函数 + fetch，便于单独验证（渲染层只管画）。</p>
 *
 * <p>接口契约（全部 `Authorization: Bearer <apiKey>`，base `https://api.commandcode.ai`）：</p>
 * <ul>
 *   <li>`/alpha/whoami?limits=1` —— 账号与组织，组织 id 是后面三个接口的 orgId；</li>
 *   <li>`/alpha/billing/credits` —— 剩余额度、5 小时窗口、周窗口、沙盒分钟；</li>
 *   <li>`/alpha/billing/subscriptions` —— 套餐与计费周期（本期开始时间给用量汇总当 since）；</li>
 *   <li>`/alpha/usage/summary` —— 本期已消费额度、请求数、Token、成功率。</li>
 * </ul>
 */

export const PLUGIN_ID = 'commandcode-usage';
export const API_BASE = 'https://api.commandcode.ai';
const CONFIG_DIR_NAME = '.commandcode';

/** CLI 里的套餐 id → 展示名；不在表里的直接显示原始 id，别猜。 */
const PLAN_LABELS: Record<string, string> = {
  'individual-go': 'Go',
  'individual-go-v1': 'Go',
  'individual-goat': 'GOAT',
  'individual-pro': 'Pro',
  'individual-pro-v1': 'Pro',
  'individual-provider': 'Provider',
  'individual-max': 'Max',
  'individual-ultra': 'Ultra',
  'teams-pro': 'Teams Pro',
};

const STATUS_LABELS: Record<string, string> = {
  active: '生效中',
  trialing: '试用中',
  past_due: '待续费',
  canceled: '已取消',
};

/** 一个窗口型配额（5 小时 / 每周）：`used` 与 `cap` 同单位，`resetAt` 是毫秒时间戳。 */
export interface WindowUsage {
  readonly used?: number;
  readonly cap?: number;
  readonly resetAt?: number;
}

interface WhoamiPayload {
  readonly user?: {readonly name?: string; readonly email?: string; readonly userName?: string};
  readonly org?: {readonly id?: string} | null;
}

interface CreditsPayload {
  readonly credits?: {
    readonly monthlyCredits?: number;
    readonly purchasedCredits?: number;
    readonly freeCredits?: number;
  };
  readonly windowLimits?: {
    readonly fiveHour?: WindowUsage | null;
    readonly weekly?: WindowUsage | null;
  } | null;
  readonly sandboxMinutes?: {
    readonly usedMinutes?: number;
    readonly limitMinutes?: number;
  } | null;
}

interface SubscriptionPayload {
  readonly data?: {
    readonly status?: string;
    readonly planId?: string | null;
    readonly currentPeriodStart?: string | null;
    readonly currentPeriodEnd?: string | null;
    readonly cancelAtPeriodEnd?: boolean;
  } | null;
}

interface SummaryPayload {
  readonly totalCredits?: number;
  readonly totalCount?: number;
  readonly totalTokensIn?: number;
  readonly totalTokensOut?: number;
  readonly successRate?: number;
}

export interface HostFsResult {
  ok?: boolean;
  error?: string;
  canceled?: boolean;
  grantId?: string;
  dir?: string;
  items?: Array<{grantId?: string; dir?: string}>;
  content?: string;
}

export interface HostFs {
  pickDirectory(req: Record<string, unknown>): Promise<HostFsResult>;
  listGrants(req: Record<string, unknown>): Promise<HostFsResult>;
  readText(req: Record<string, unknown>): Promise<HostFsResult>;
}

/** 面板要展示的一屏数据：接口字段名别漏到渲染层。 */
export interface UsageSnapshot {
  readonly owner: string;
  readonly email: string;
  readonly planLabel: string;
  readonly status: string;
  readonly periodEnd: string | null;
  readonly cancelAtPeriodEnd: boolean;
  /** 本期已用额度（来自 usage summary）。 */
  readonly usedCredits: number;
  /** 还能用的额度：月度 + 已购 + 赠送（来自 billing credits）。 */
  readonly remainingCredits: number;
  readonly fiveHour: WindowUsage | null;
  readonly weekly: WindowUsage | null;
  readonly sandboxUsed: number;
  readonly sandboxLimit: number;
  readonly requestCount: number;
  readonly tokensIn: number;
  readonly tokensOut: number;
  readonly successRate: number;
}

export interface AuthResult {
  readonly apiKey: string | null;
  readonly error: string | null;
  /** 还没授权过 `.commandcode` 目录：界面给授权按钮，而不是直接报错。 */
  readonly needsGrant: boolean;
}

export function resolveHostFs(): HostFs | null {
  const globals = globalThis as unknown as {LingXi?: {hostFs?: HostFs}};
  return globals.LingXi?.hostFs ?? null;
}

function normalizeDir(dir: unknown): string {
  return String(dir ?? '')
    .replace(/[\\/]+$/, '')
    .toLowerCase();
}

/** 读已授权目录里的 `auth.json` 拿 apiKey；没授权过就返回 `needsGrant`，由界面引导授权。 */
export async function readApiKey(): Promise<AuthResult> {
  const hostFs = resolveHostFs();
  if (!hostFs) {
    return {
      apiKey: null,
      error: '宿主没有暴露本地文件能力（globalThis.LingXi.hostFs），读不到 auth.json',
      needsGrant: false,
    };
  }
  const listed = await hostFs.listGrants({pluginId: PLUGIN_ID});
  const grants = listed.ok ? (listed.items ?? []) : [];
  const grant = grants.find(item => normalizeDir(item.dir).endsWith(CONFIG_DIR_NAME));
  if (!grant?.grantId) return {apiKey: null, error: null, needsGrant: true};

  const read = await hostFs.readText({pluginId: PLUGIN_ID, grantId: grant.grantId, relPath: 'auth.json'});
  if (!read.ok || typeof read.content !== 'string') {
    return {apiKey: null, error: `读取 auth.json 失败：${read.error ?? '内容为空'}`, needsGrant: false};
  }
  try {
    const parsed = JSON.parse(read.content) as {apiKey?: unknown};
    const apiKey = typeof parsed.apiKey === 'string' ? parsed.apiKey.trim() : '';
    if (!apiKey) return {apiKey: null, error: 'auth.json 里没有 apiKey，先用 cmdc 登录一次', needsGrant: false};
    return {apiKey, error: null, needsGrant: false};
  } catch {
    return {apiKey: null, error: 'auth.json 不是合法 JSON，可能已损坏', needsGrant: false};
  }
}

function buildQuery(params: Record<string, string | null | undefined>): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value) search.set(key, value);
  }
  const text = search.toString();
  return text ? `?${text}` : '';
}

async function fetchJson<T>(apiKey: string, path: string): Promise<T> {
  const response = await fetch(`${API_BASE}${path}`, {headers: {Authorization: `Bearer ${apiKey}`}});
  if (response.status === 401) throw new Error('apiKey 已失效：重新登录 cmdc 后再刷新');
  if (!response.ok) throw new Error(`${path} 返回 HTTP ${response.status}`);
  return (await response.json()) as T;
}

function resolvePlanLabel(planId: string | null | undefined): string {
  if (!planId) return '未知套餐';
  return PLAN_LABELS[planId] ?? planId;
}

function resolveStatusLabel(status: string | null | undefined): string {
  if (!status) return '未知状态';
  return STATUS_LABELS[status] ?? status;
}

/** 串起四个接口，返回一屏数据。任何一枪失败都明确抛出，不静默降级成半屏。 */
export async function fetchSnapshot(apiKey: string): Promise<UsageSnapshot> {
  const whoami = await fetchJson<WhoamiPayload>(apiKey, '/alpha/whoami?limits=1');
  const orgId = whoami.org?.id ?? null;
  const [credits, subscription] = await Promise.all([
    fetchJson<CreditsPayload>(apiKey, `/alpha/billing/credits${buildQuery({orgId})}`),
    fetchJson<SubscriptionPayload>(apiKey, `/alpha/billing/subscriptions${buildQuery({orgId})}`),
  ]);
  const plan = subscription.data ?? null;
  const summary = await fetchJson<SummaryPayload>(
    apiKey,
    `/alpha/usage/summary${buildQuery({orgId, since: plan?.currentPeriodStart ?? null})}`,
  );

  return {
    owner: whoami.user?.name || whoami.user?.userName || '未知账号',
    email: whoami.user?.email ?? '',
    planLabel: resolvePlanLabel(plan?.planId),
    status: resolveStatusLabel(plan?.status),
    periodEnd: plan?.currentPeriodEnd ?? null,
    cancelAtPeriodEnd: Boolean(plan?.cancelAtPeriodEnd),
    usedCredits: summary.totalCredits ?? 0,
    remainingCredits:
      (credits.credits?.monthlyCredits ?? 0) +
      (credits.credits?.purchasedCredits ?? 0) +
      (credits.credits?.freeCredits ?? 0),
    fiveHour: credits.windowLimits?.fiveHour ?? null,
    weekly: credits.windowLimits?.weekly ?? null,
    sandboxUsed: credits.sandboxMinutes?.usedMinutes ?? 0,
    sandboxLimit: credits.sandboxMinutes?.limitMinutes ?? 0,
    requestCount: summary.totalCount ?? 0,
    tokensIn: summary.totalTokensIn ?? 0,
    tokensOut: summary.totalTokensOut ?? 0,
    successRate: summary.successRate ?? 0,
  };
}
