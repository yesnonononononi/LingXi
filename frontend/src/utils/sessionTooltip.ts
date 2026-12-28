import {t} from '../i18n';
import {formatDateTime} from './time';

/** 悬浮提示里的一行元信息：`label` 是字段名，`value` 是已格式化好的读数。 */
export interface SessionTooltipMeta {
  label: string;
  value: string;
}

/**
 * 侧栏会话行悬浮提示的元信息。
 *
 * <p><b>为什么需要它</b>：侧栏行宽只够一个标题和行尾状态，创建时间无处可放；
 * 而「这个会话是什么时候建的」恰恰是用户回看历史时最常问的一句，放到悬浮提示里不挤行宽。</p>
 *
 * <p>只放静止态看不到的字段：会话名已经是提示标题，行尾 age 标签已经说了最近活动时间，
 * 再重复一遍就是把提示做成行的影子。</p>
 *
 * @param session 会话（只用到 createdAt）
 * @returns 元信息行；会话缺失或时间不可解析时返回空数组，提示只留标题
 */
export function sessionTooltipMeta(session: {
  createdAt?: number;
  externalPeerKey?: string | null;
  executorAgentName?: string | null;
} | null | undefined): SessionTooltipMeta[] {
  const rows: SessionTooltipMeta[] = [];
  if (session?.externalPeerKey) {
    const name = session.executorAgentName?.trim() || session.externalPeerKey;
    rows.push({label: t('chat.sidebar.externalDriver'), value: `${name} · ACP`});
  }
  const created = formatDateTime(session?.createdAt);
  if (created) {
    rows.push({label: t('chat.sidebar.createdAt'), value: created});
  }
  return rows;
}
