import {onBeforeUnmount, ref, watch} from 'vue';
import type {DraftImageRef, SessionAttachmentRef, SessionDraftPayload} from '../services/draft';
import {
  deleteDraftImage,
  draftImageUrl,
  fetchDraft,
  flushDraft,
  saveDraft,
  uploadDraftImage,
  uploadSessionAttachment,
} from '../services/draft';
import {isOk} from '../utils/api';
import {t} from '../i18n';

/**
 * 输入区与草稿的接线口。
 *
 * <p>实现方（ChatInputArea）是正文与附件列表的唯一使用者，本模块只经它读写，
 * 不另存一份正文 —— 两份真源必然有一份会过期。</p>
 */
export interface ChatDraftBridge {
  /** 当前会话 id；null 表示还没有会话，草稿无处可存。 */
  sessionId: () => string | null;
  readText: () => string;
  writeText: (text: string) => void;
  readImages: () => DraftImageRef[];
  /**
   * 用草稿里的图片替换输入区附件列表。
   *
   * @param sessionId 这批图片属于哪个会话 —— 显式传而不是让实现方读 props：
   *        切会话时父组件的 watch 可能早于子组件 props 更新，读 props 会拼出上一个会话的地址。
   */
  applyImages: (sessionId: string, images: DraftImageRef[]) => void;
  /** 需要一张图上传到草稿但当前还没有会话时，按当前工作空间取一条草稿会话。 */
  resolveSessionId?: () => Promise<string | null>;
}

const EMPTY: SessionDraftPayload = {text: '', images: []};

/**
 * 草稿正文与图片的存取。
 *
 * <p><b>只有四个保存时机</b>（用户明确否决过定时/防抖周期保存）：切会话前、输入框失焦、
 * 窗口关闭前、发送受理成功后清空。周期性写库在桌面端等于每秒一次磁盘 + 一次网络，
 * 还会把「用户正在打的字」变成服务端事实。</p>
 */
export function useChatDraft(bridge: ChatDraftBridge) {
  const saving = ref(false);
  /** 当前输入区内容属于哪个会话：切走时只写回它，避免把 A 的字存进 B。 */
  let loadedFor: string | null = null;
  let lastSaved: SessionDraftPayload = EMPTY;
  /** 当前会话最近一次已落盘或已入队写回的目标快照：避免前一次写未返回时，后续清空被误判为无变化。 */
  let lastSubmitted: SessionDraftPayload | null = EMPTY;
  /** 同会话串行写链与写序号：防止失焦保存与发送清空并发乱序，旧快照反向覆盖新状态。 */
  const writeChains = new Map<string, Promise<void>>();
  const writeSeqs = new Map<string, number>();
  /** 载入竞态令牌：连续切换时只让最后一次载入落地。 */
  let loadToken = 0;
  /** 输入区当前内容所属的会话：切过去时**不要**用服务端草稿覆盖它。 */
  const adoptedSessionIds = new Set<string>();

  /**
   * 认领一个会话：输入区现在的内容就是它的草稿。
   *
   * <p>用在「为当前输入（正文/图片）刚建出会话」的时刻 —— 此时服务端草稿是空的，
   * 照常载入会把用户刚打的内容与刚上传的图冲掉。</p>
   */
  const adoptSession = (sessionId: string): void => {
    adoptedSessionIds.add(sessionId);
  };

  const readSnapshot = (): SessionDraftPayload => ({
    text: bridge.readText(),
    images: bridge.readImages().map(image => ({id: image.id, name: image.name})),
  });

  const isSame = (left: SessionDraftPayload, right: SessionDraftPayload): boolean =>
    left.text === right.text
    && left.images.length === right.images.length
    && left.images.every((image, index) => image.id === right.images[index].id);

  /** 静默写回：草稿不是关键路径，失败只留日志（弹窗会打断用户正在打的字）。 */
  const saveFor = (sessionId: string, snapshot: SessionDraftPayload, force = false): Promise<void> => {
    if (!force && loadedFor === sessionId && lastSubmitted && isSame(snapshot, lastSubmitted)) {
      return writeChains.get(sessionId) ?? Promise.resolve();
    }
    const seq = (writeSeqs.get(sessionId) ?? 0) + 1;
    writeSeqs.set(sessionId, seq);
    if (loadedFor === sessionId) lastSubmitted = snapshot;

    const prev = writeChains.get(sessionId) ?? Promise.resolve();
    const task = prev.then(async () => {
      // 后面已有更新的写入意图时跳过过期的中间写，减少无效 PUT 且避免覆盖新状态。
      if (writeSeqs.get(sessionId) !== seq) return;
      saving.value = true;
      try {
        const result = await saveDraft(sessionId, snapshot);
        if (!isOk(result.code)) {
          console.warn('保存会话草稿失败（忽略）:', result.errMsg);
          if (loadedFor === sessionId && writeSeqs.get(sessionId) === seq) {
            lastSubmitted = null;
          }
          return;
        }
        if (loadedFor === sessionId && writeSeqs.get(sessionId) === seq) {
          lastSaved = snapshot;
        }
      } catch (error) {
        console.warn('保存会话草稿失败（忽略）:', error);
        if (loadedFor === sessionId && writeSeqs.get(sessionId) === seq) {
          lastSubmitted = null;
        }
      } finally {
        if (writeSeqs.get(sessionId) === seq) saving.value = false;
      }
    });
    writeChains.set(sessionId, task);
    return task;
  };

  /** 失焦 / 卸载 / 发送前调用：把当前内容写回它所属的会话。 */
  const saveNow = async (): Promise<void> => {
    if (!loadedFor) return;
    await saveFor(loadedFor, readSnapshot());
  };

  /** 切到某会话：读它的草稿填进输入区；没有草稿就把输入区清空。 */
  const loadFor = async (sessionId: string): Promise<void> => {
    const token = ++loadToken;
    try {
      const result = await fetchDraft(sessionId);
      if (token !== loadToken) return;
      const draft = isOk(result.code) && result.data ? result.data : EMPTY;
      loadedFor = sessionId;
      lastSaved = {text: draft.text ?? '', images: draft.images ?? []};
      lastSubmitted = lastSaved;
      bridge.writeText(lastSaved.text);
      bridge.applyImages(sessionId, lastSaved.images);
    } catch (error) {
      if (token !== loadToken) return;
      console.warn('读取会话草稿失败（按空草稿处理）:', error);
      loadedFor = sessionId;
      lastSaved = EMPTY;
      lastSubmitted = EMPTY;
      bridge.writeText('');
      bridge.applyImages(sessionId, []);
    }
  };

  /**
   * 从服务端草稿删掉一张图。
   *
   * <p><b>不能只靠 {@link saveNow}</b>：草稿 JSON 里只是图片引用列表，而张数上限数的是
   * 草稿目录里的文件。只改引用不删字节，额度就永远被孤儿文件占着（删了 3 张却只能再传 6 张）。</p>
   */
  const deleteImage = async (imageId: string): Promise<void> => {
    const sessionId = loadedFor ?? bridge.sessionId();
    if (!sessionId) return;
    try {
      const result = await deleteDraftImage(sessionId, imageId);
      if (!isOk(result.code)) {
        console.warn('删除草稿图片失败:', result.errMsg);
      }
    } catch (error) {
      console.warn('删除草稿图片失败:', error);
    }
  };

  /** 上传一张图片到当前会话的草稿；没有会话时按需取一条草稿会话。 */
  const uploadImage = async (file: File): Promise<DraftImageRef | null> => {
    let sessionId = bridge.sessionId();
    if (!sessionId && bridge.resolveSessionId) {
      sessionId = await bridge.resolveSessionId();
      // 这张图就是新会话草稿的全部内容：别在切换时用服务端空草稿把输入区（含这张图）冲掉。
      if (sessionId) adoptSession(sessionId);
    }
    if (!sessionId) {
      console.warn('没有可用会话，放弃上传图片:', file.name);
      return null;
    }
    try {
      const result = await uploadDraftImage(sessionId, file);
      if (!isOk(result.code) || !result.data?.id) {
        console.warn('上传草稿图片失败:', result.errMsg);
        return null;
      }
      return {id: String(result.data.id), name: result.data.name || file.name};
    } catch (error) {
      console.warn('上传草稿图片失败:', error);
      return null;
    }
  };

  /** 上传一个文档/文本附件到当前会话；`sourcePath` 为工作区相对来源路径（可选）。没有会话时复用同一条草稿会话预建链路。 */
  const uploadAttachment = async (file: File, sourcePath?: string): Promise<SessionAttachmentRef | null> => {
    let sessionId = bridge.sessionId();
    if (!sessionId && bridge.resolveSessionId) {
      sessionId = await bridge.resolveSessionId();
      if (sessionId) adoptSession(sessionId);
    }
    if (!sessionId) {
      console.warn('没有可用会话，放弃上传附件:', file.name);
      return null;
    }
    try {
      const result = await uploadSessionAttachment(sessionId, file, sourcePath);
      if (!isOk(result.code) || !result.data?.id) {
        console.warn('上传会话附件失败:', result.errMsg);
        return null;
      }
      return result.data;
    } catch (error) {
      console.warn('上传会话附件失败:', error);
      return null;
    }
  };

  /** 发送受理成功后清空服务端草稿：正文与图片引用一起清，避免下次进会话又被灌回来。 */
  const clearAfterSend = (): void => {
    const sessionId = loadedFor ?? bridge.sessionId();
    if (!sessionId) return;
    lastSaved = EMPTY;
    void saveFor(sessionId, EMPTY, true);
  };

  /** 草稿图片的浏览地址（乐观气泡用，稳定且跨对账有效）。 */
  const imageUrl = (sessionId: string, imageId: string): string => draftImageUrl(sessionId, imageId);

  watch(() => bridge.sessionId(), async (next, previous) => {
    if (previous && previous !== next) {
      // 切会话前先把旧会话的内容写回：晚一步输入区就被新会话的草稿覆盖了。
      await saveFor(previous, readSnapshot());
    }
    if (next) {
      if (adoptedSessionIds.delete(next)) {
        // 这个会话是为当前输入刚建的：把输入区现有内容记成它的草稿基线，不作覆盖。
        loadedFor = next;
        lastSaved = readSnapshot();
        lastSubmitted = lastSaved;
        loadToken += 1;
        return;
      }
      await loadFor(next);
      return;
    }
    // 回到「没有会话」：输入区内容不再属于任何会话，不清空也不写库（新建会话时会重新载入）。
    loadedFor = null;
    lastSaved = EMPTY;
    lastSubmitted = EMPTY;
    loadToken += 1;
  }, {immediate: true});

  /** 关闭窗口前最后一次写：keepalive 保证页面走了请求也能发完。 */
  const handleBeforeUnload = (): void => {
    if (!loadedFor) return;
    flushDraft(loadedFor, readSnapshot());
  };
  window.addEventListener('beforeunload', handleBeforeUnload);

  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', handleBeforeUnload);
    void saveNow();
  });

  return {saving, saveNow, uploadImage, uploadAttachment, deleteImage, clearAfterSend, imageUrl, adoptSession};
}

/** 草稿为空时的默认文案来源：调用方展示失败态时统一用它，避免各处各写一句。 */
export const DRAFT_EMPTY_HINT = (): string => t('chat.input.placeholderDefault');
