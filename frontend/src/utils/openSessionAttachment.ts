import {getApiBaseUrl, resolveBackendOrigin} from './apiConfig';
import {authFetch} from './apiToken';

export interface OpenSessionAttachmentInput {
  sessionId: string | number | null | undefined;
  attachmentId: string;
  name: string;
  extension?: string;
}

export interface OpenSessionAttachmentOutcome {
  ok: boolean;
  revealed?: boolean;
  error?: string;
}

/** 落盘结果：成功必带绝对路径，失败必带原因（调用方不必再判空）。 */
export type SessionAttachmentFileOutcome = { ok: true; path: string } | { ok: false; error: string };

/** 会话 id 归一成纯数字串；会话未就绪（空值或非数字）返回空串。 */
function sessionIdOf(sessionId: string | number | null | undefined): string {
  const sid = sessionId != null ? String(sessionId).trim() : '';
  return /^\d+$/.test(sid) ? sid : '';
}

/**
 * 把会话附件落到本机临时目录，返回可交给文件管理器与右侧预览框的绝对路径。
 *
 * <p>为什么这里只能经主进程拿路径：附件元数据只有 id / 文件名 / 大小，没有绝对路径 —— 原件在
 * 后端的数据目录里，前端从不持有那个路径（见 `SessionAttachmentStore` 的接口契约）。主进程写下的
 * 临时副本是渲染层唯一能拿到的本机文件，文件名沿用原始展示名。
 *
 * <p>Web 端不降级：下载产物在浏览器里没有路径，「在文件管理器中打开」与「预览」都无从谈起。
 */
export async function resolveSessionAttachmentFile(
  input: OpenSessionAttachmentInput
): Promise<SessionAttachmentFileOutcome> {
  const sid = sessionIdOf(input.sessionId);
  if (!sid) {
    return {ok: false, error: '当前会话尚未就绪，无法打开附件'};
  }
  const bridge = typeof window !== 'undefined' ? window.electronAPI?.materializeSessionAttachment : undefined;
  if (!bridge) {
    return {ok: false, error: '当前环境不支持读取本机附件文件'};
  }
  try {
    const res = await bridge({
      sessionId: sid,
      attachmentId: input.attachmentId,
      name: input.name,
      extension: input.extension,
      baseUrl: resolveBackendOrigin(),
    });
    if (!res.ok) {
      return {ok: false, error: res.error || '读取附件文件失败'};
    }
    return {ok: true, path: res.data.path};
  } catch (err) {
    return {ok: false, error: err instanceof Error ? err.message : '读取附件文件失败'};
  }
}

/**
 * 打开会话文件附件：桌面端经主进程安全落到临时目录并调起系统默认程序，
 * Web 端回退到浏览器拉取并触发下载/打开。
 */
export async function openSessionAttachment(
  input: OpenSessionAttachmentInput
): Promise<OpenSessionAttachmentOutcome> {
  const sid = sessionIdOf(input.sessionId);
  if (!sid) {
    return {ok: false, error: '当前会话尚未就绪，无法打开附件'};
  }
  const bridge = typeof window !== 'undefined' ? window.electronAPI?.openSessionAttachment : undefined;
  if (bridge) {
    try {
      const baseUrl = resolveBackendOrigin();
      const res = await bridge({
        sessionId: sid,
        attachmentId: input.attachmentId,
        name: input.name,
        extension: input.extension,
        baseUrl,
      });
      if (!res.ok) {
        return {ok: false, error: res.error || '打开文件失败'};
      }
      return {ok: true, revealed: res.data?.revealed === true};
    } catch (err) {
      return {ok: false, error: err instanceof Error ? err.message : '打开文件失败'};
    }
  }

  try {
    const baseUrl = getApiBaseUrl();
    const url = `${baseUrl}/session/${encodeURIComponent(sid)}/attachments/${encodeURIComponent(input.attachmentId)}`;
    const response = await authFetch(url);
    if (!response.ok) {
      return {ok: false, error: response.status === 404 ? '附件不存在或已被清理' : '打开文件失败'};
    }
    const blob = await response.blob();
    const objectUrl = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = objectUrl;
    anchor.download = input.name;
    anchor.click();
    setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
    return {ok: true};
  } catch (err) {
    return {ok: false, error: err instanceof Error ? err.message : '打开文件失败'};
  }
}
