import {ref, shallowRef, watch, type Ref} from 'vue';
import {t} from '../../i18n';
import {AgentAPI} from '../../services/agent';
import type {PendingTaskEntry, PendingTaskSnapshot, PendingTaskUpdate} from '../../types/chat';
import type {PendingQueueChanged} from '../../types/pendingQueue';
import type {Result} from '../../services/types';
import {isOk} from '../../utils/api';

/**
 * 兜底轮询间隔：主路径是 SSE 的 {@code PENDING_QUEUE_CHANGED}，这里只防「事件丢了 / 流没连上」。
 *
 * <p>队列的每一种变化都由后端发事件（入队、撤销、暂停、派发消费），用户动作本身还会主动
 * {@link refresh}，所以按秒轮询纯粹是白刷请求。留一条慢速兜底：断线期间的事件不补发，
 * 兜底是那段时间唯一的对齐手段。</p>
 */
const FALLBACK_INTERVAL_MS = 60_000;

/** 回填用：附件 id 与它读出来的 `File` 一一对应（见 `attachmentFiles`）。 */
export interface PendingAttachmentFile {
  id: string;
  file: File;
}

export function usePendingChatQueue(sessionId: Readonly<Ref<string | null>>) {
  const snapshot = shallowRef<PendingTaskSnapshot | null>(null);
  const error = ref('');
  const changing = ref(false);
  /**
   * 入队占位：点击发出的那一瞬间后端还没有快照，先渲染一条本地幽灵行。
   *
   * <p>没有它，用户从点击到快照回查之间看到的是一块空面板 —— 后端入队在毫秒级，
   * 但"点了没反应"的观感与耗时无关，只与有没有即时反馈有关。</p>
   *
   * <p>它<strong>不是</strong>队列数据的第二份真相：不可拖、不可编辑、不可撤销，
   * 快照一到就撤（见 {@link refresh}），拿不到回执时由发送链路在 finally 撤。</p>
   */
  const placeholder = shallowRef<string | null>(null);
  let revision = 0;
  let timer: ReturnType<typeof setTimeout> | null = null;

  function stopPolling() {
    if (timer !== null) {
      clearTimeout(timer);
      timer = null;
    }
  }

  async function refresh(owner = sessionId.value) {
    if (!owner || owner !== sessionId.value) return;
    const request = ++revision;
    try {
      const result = await AgentAPI.pendingCommands(owner);
      if (request !== revision || owner !== sessionId.value) return;
      if (isOk(result.code) && Array.isArray(result.data?.entries)) {
        snapshot.value = result.data;
        // 快照里已经有内容 ⇒ 后端那条已经落库，占位使命结束，不必等调用方收尾。
        if (result.data.entries.length > 0) placeholder.value = null;
      }
    } catch (cause) {
      if (request === revision && owner === sessionId.value) console.warn('读取待发送队列失败:', cause);
    }
  }

  /**
   * 递归 setTimeout 而不是 setInterval。
   *
   * <p>用 setInterval 的话，上一轮请求还没回来时会叠加请求；递归版天然串行，
   * 间隔在每轮结束时重算。</p>
   */
  function schedule(owner: string) {
    stopPolling();
    timer = setTimeout(async () => {
      timer = null;
      if (sessionId.value !== owner) return;
      if (!changing.value) await refresh(owner);
      if (sessionId.value === owner) schedule(owner);
    }, FALLBACK_INTERVAL_MS);
  }

  /**
   * 收到后端队列变化事件：只回查，不按事件内容改本地快照。
   *
   * <p>不重排兜底定时器：事件里不带快照、可能连着来好几条，每次都重排会让兜底永远轮不到 ——
   * 真丢了一帧事件就再没有第二次机会。</p>
   */
  function onQueueChanged(event: PendingQueueChanged) {
    if (String(event.sessionId) !== sessionId.value) return;
    void refresh();
  }

  watch(sessionId, (owner, _previous, onCleanup) => {
    snapshot.value = null;
    placeholder.value = null;
    error.value = '';
    if (!owner) {
      stopPolling();
      return;
    }
    void refresh(owner);
    schedule(owner);
    onCleanup(() => {
      revision++;
      stopPolling();
    });
  }, {immediate: true});

  async function change(action: (owner: string) => Promise<Result<void>>): Promise<boolean> {
    const owner = sessionId.value;
    if (!owner || changing.value) return false;
    changing.value = true;
    error.value = '';
    let ok = false;
    try {
      const result = await action(owner);
      if (!isOk(result.code)) throw new Error(result.errMsg || t('chat.pending.operationFailed'));
      ok = true;
    } catch (cause) {
      if (owner === sessionId.value) {
        error.value = cause instanceof Error ? cause.message : t('chat.pending.operationFailed');
      }
    } finally {
      await refresh(owner);
      if (owner === sessionId.value) schedule(owner);
      changing.value = false;
    }
    return ok;
  }

  /** 缩略图地址：图片字节按需加载，绝不进快照。 */
  function attachmentUrl(pendingId: string, attachmentId: string): string {
    return sessionId.value
      ? AgentAPI.pendingAttachmentUrl(sessionId.value, pendingId, attachmentId)
      : '';
  }

  /**
   * 把一条排队消息的图片读成 {@link File}，供「回填编辑」回填附件。
   *
   * <p>返回 **id 与 File 的配对**而不是裸数组：调用方要用「同一个 File 对象还在不在」
   * 判断用户保留了哪几张，配对一旦丢了就只能按文件名猜，同名图会串。</p>
   *
   * <p>调用方必须在 cancel **之前**调用：撤销会把磁盘上的附件一起删掉，
   * 顺序反了就只能回填出文字，用户得重新挑图。</p>
   */
  async function attachmentFiles(entry: PendingTaskEntry): Promise<PendingAttachmentFile[]> {
    const owner = sessionId.value;
    if (!owner || entry.attachments.length === 0) return [];
    const restored: PendingAttachmentFile[] = [];
    for (const attachment of entry.attachments) {
      try {
        const response = await fetch(AgentAPI.pendingAttachmentUrl(owner, entry.id, attachment.id));
        if (!response.ok) continue;
        const blob = await response.blob();
        restored.push({
          id: attachment.id,
          file: new File([blob], attachment.name, {type: blob.type || 'image/png'}),
        });
      } catch (cause) {
        console.warn('读取待发送图片失败:', cause);
      }
    }
    return restored;
  }

  return {
    snapshot, placeholder, error, changing, refresh, attachmentUrl, attachmentFiles, onQueueChanged,
    /** 入队占位：点击即显示，快照到达或调用方收尾时清（两者任一即可，见 placeholder 注释）。 */
    beginLocalEnqueue: (input: string) => { placeholder.value = input; },
    endLocalEnqueue: () => { placeholder.value = null; },
    cancel: (id: string) => change(owner => AgentAPI.cancelPendingCommand(owner, id)),
    confirm: (id: string) => change(owner => AgentAPI.confirmPendingCommand(owner, id)),
    /**
     * 原位修改：只改这一条，不撤销、也不重新上传被保留的图。
     *
     * <p>`keepAttachmentIds` 传 `undefined` 表示「附件不动」；传数组表示只留列出的那些。</p>
     */
    update: (id: string, request: PendingTaskUpdate) =>
      change(owner => AgentAPI.updatePendingCommand(owner, id, request)),
    /**
     * 重排：把整条队列按新顺序提交。
     *
     * <p>这里不先改本地快照：顺序的权威在库里，写完 `change` 必然回查一次。
     * 乐观重排一旦被拒（比如期间某条已被派发掉），界面就得自己回滚，
     * 等于多造一份注定过期的真相。</p>
     */
    reorder: (ids: string[]) => change(owner => AgentAPI.reorderPendingCommands(owner, ids)),
    /**
     * 立即发送队头：后端取消本轮执行（不暂停队列），队头随后被派发出去。
     *
     * <p>不传 pendingId：能点的只有队头一条，谁来当队头由后端按顺序判定 ——
     * 前端手里的序号可能已经过期，把 id 传上去只会多一处「传的与真正发的不是同一条」的错位。</p>
     */
    sendNow: () => change(owner => AgentAPI.dispatchPendingCommandNow(owner)),
    resume: () => change(owner => AgentAPI.resumePendingCommands(owner)),
  };
}
