import {getApiBaseUrl} from './apiConfig';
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

/**
 * 打开会话文件附件：桌面端经主进程安全落到临时目录并调起系统默认程序，
 * Web 端回退到浏览器拉取并触发下载/打开。
 */
export async function openSessionAttachment(
  input: OpenSessionAttachmentInput
): Promise<OpenSessionAttachmentOutcome> {
  const sid = input.sessionId != null ? String(input.sessionId).trim() : '';
  if (!sid || !/^\d+$/.test(sid)) {
    return {ok: false, error: '当前会话尚未就绪，无法打开附件'};
  }
  const bridge = typeof window !== 'undefined' ? window.electronAPI?.openSessionAttachment : undefined;
  if (bridge) {
    try {
      const baseUrl = getApiBaseUrl() || (typeof window !== 'undefined' ? window.location.origin : '');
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
