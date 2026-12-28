import {t} from '../i18n';

/**
 * 外部 ACP 会话标识图标（viewBox 0 0 24 24，stroke=currentColor，与侧栏分叉/置顶图标同一尺寸口径）。
 *
 * <p>采用外部接入插头（Plug）轮廓：在 12×12 侧栏徽标位清晰可辨，语义直指外部 ACP harness 会话。</p>
 */
export const EXTERNAL_SESSION_PATHS: readonly string[] = [
  'M12 22v-5',
  'M9 8V2',
  'M15 8V2',
  'M18 8v5a4 4 0 0 1-4 4h-4a4 4 0 0 1-4-4V8Z',
];

/** 侧栏外部 ACP 会话徽标提示文案：有外部执行体名称或 peerKey 时一并展示。 */
export function externalSessionBadgeTitle(session: {
  externalPeerKey?: string | null;
  executorAgentName?: string | null;
} | null | undefined): string {
  const label = session?.executorAgentName?.trim() || session?.externalPeerKey?.trim();
  return label
    ? t('chat.sidebar.externalBadgeNamed', {name: label})
    : t('chat.sidebar.externalBadge');
}
