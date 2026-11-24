import {onBeforeUnmount, ref, watch, type Ref} from 'vue';
import {hostContext} from '../host';
import {createLocalId} from './ids';

/** 设计原型在工作区里的固定目录；主进程写口按同一前缀做白名单。 */
export const DESIGN_DOCUMENT_DIR = '.lingxi/design/';

export type DesignDocumentStatus = 'unbound' | 'dirty' | 'saving' | 'saved' | 'error';

/** 由文件名生成工作区内的原型路径：只保留主进程白名单允许的字符。 */
export function buildDesignDocumentPath(fileName: string): string {
  const base = (fileName || 'design-prototype')
    .replace(/\.html?$/i, '')
    .replace(/[^\w\u4e00-\u9fa5.-]+/g, '-')
    .replace(/^[.-]+/, '') || 'design-prototype';
  return `${DESIGN_DOCUMENT_DIR}${base}.html`;
}

/** 主进程读盘时会把换行统一成 LF，比较「是不是自己刚写的」前要同样处理。 */
const normalizeContent = (content: string): string => content.replace(/\r\n?/g, '\n');

/**
 * 设计画布与工作区文件的绑定（插件版）：保存、Agent 改写都落在同一个文件上。
 *
 * <p>与宿主旧实现的区别只有取能力的路径：写盘与监听走 `ctx.workspace`，不再直接摸渲染层的 IPC 对象
 * ——那是契约外行为，既没有类型也拿不到停用回收。</p>
 *
 * <p>自己写盘也会触发监听，所以记住最后一次写入的内容，读回相同内容时不算外部改动，
 * 否则每次保存都会把画布重载一遍、丢掉选中状态。</p>
 */
export function useDesignDocument(options: {
  sessionId: Ref<string | number | undefined | null>;
  ensureSession?: (titleSeed?: string) => Promise<string | null | undefined>;
  onExternalChange: (content: string) => void;
}) {
  const boundPath = ref('');
  const status = ref<DesignDocumentStatus>('unbound');
  const error = ref('');
  const activeSessionId = ref('');

  let releaseWatch: (() => void) | undefined;
  let lastKnownContent = '';
  const watchKey = createLocalId('design-watch');

  watch(options.sessionId, (next, prev) => {
    if (next !== prev) {
      activeSessionId.value = next != null && next !== '' ? String(next) : '';
    }
  });

  const resolveCurrentSessionId = (): string => {
    const id = options.sessionId.value;
    if (id != null && id !== '') return String(id);
    return activeSessionId.value;
  };

  const resolveOrEnsureSessionId = async (titleSeed?: string): Promise<string> => {
    const current = resolveCurrentSessionId();
    if (current) return current;
    if (options.ensureSession) {
      const created = await options.ensureSession(titleSeed);
      if (created != null && created !== '') {
        activeSessionId.value = String(created);
        return activeSessionId.value;
      }
    }
    throw new Error('请先创建会话，再把设计原型交给 AI');
  };

  const workspace = () => {
    const api = hostContext().workspace;
    if (!api) throw new Error('当前宿主未提供工作区能力（仅内置插件可用）');
    return api;
  };

  const attachWatch = async (sessionId: string): Promise<void> => {
    if (releaseWatch || !boundPath.value) return;
    const watch = await workspace().watchFile({sessionId, path: boundPath.value}, content => {
      const normalized = normalizeContent(content);
      if (normalized === lastKnownContent) return;
      lastKnownContent = normalized;
      options.onExternalChange(content);
      // 重载会走画布的快照逻辑并标记未保存，这里改回：画布此刻与文件一致
      status.value = 'saved';
    });
    releaseWatch = watch.dispose;
  };

  /** 保存画布内容；首次保存时按文件名绑定路径并开始监听。 */
  const save = async (content: string, fileName: string): Promise<string> => {
    status.value = 'saving';
    error.value = '';
    try {
      const sessionId = await resolveOrEnsureSessionId(fileName);
      if (!boundPath.value) boundPath.value = buildDesignDocumentPath(fileName);
      await workspace().writeDesignDocument({sessionId, path: boundPath.value, content});
      // 先记下内容再建监听：监听回调读回的就是这一份，不能被当成 Agent 改动
      lastKnownContent = normalizeContent(content);
      status.value = 'saved';
      await attachWatch(sessionId);
      return boundPath.value;
    } catch (err) {
      status.value = 'error';
      error.value = err instanceof Error ? err.message : '保存设计原型失败';
      throw err;
    }
  };

  const markDirty = (): void => {
    if (boundPath.value && status.value !== 'saving') status.value = 'dirty';
  };

  const unbind = (): void => {
    releaseWatch?.();
    releaseWatch = undefined;
    lastKnownContent = '';
    boundPath.value = '';
    activeSessionId.value = '';
    status.value = 'unbound';
    error.value = '';
  };

  onBeforeUnmount(() => {
    releaseWatch?.();
    releaseWatch = undefined;
  });

  return {boundPath, status, error, activeSessionId, save, markDirty, unbind, watchKey};
}
