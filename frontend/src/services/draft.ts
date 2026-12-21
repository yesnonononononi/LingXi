import http from './interceptor';
import type {Result} from './types';
import {getApiBaseUrl} from '../utils/apiConfig';
import {authFetch, mediaUrl} from '../utils/apiToken';

/**
 * 会话草稿（正文 + 图片引用）的接口层。
 *
 * <p>契约冻结，路径与字段名不得改动：
 * {@code GET/PUT /session/{id}/draft}、{@code POST /session/{id}/draft/images}（字段名 image）、
 * {@code GET /session/{id}/draft/images/{imageId}}。</p>
 */

/** 一张草稿图片的引用：字节在服务端，前端只持有 id 与展示名。 */
export interface DraftImageRef {
  id: string;
  name: string;
}

/** 一个会话文档/文本附件的引用：字节在服务端，前端只持有标识与元数据（绝不持有路径）。 */
export interface SessionAttachmentRef {
  id: string;
  name: string;
  size: number;
  mime: string;
  kind: 'document' | 'text';
}

/** 写回草稿的正文（{@code updatedAt} 由后端补）。 */
export interface SessionDraftPayload {
  text: string;
  images: DraftImageRef[];
}

/** 读到草稿。 */
export interface SessionDraft extends SessionDraftPayload {
  updatedAt?: string;
}

function draftPath(sessionId: string): string {
  return `/session/${encodeURIComponent(sessionId)}/draft`;
}

/** 读草稿：没有草稿时后端返回空正文与空图片表，不当作错误。 */
export async function fetchDraft(sessionId: string): Promise<Result<SessionDraft>> {
  return http.get<unknown, Result<SessionDraft>>(draftPath(sessionId));
}

/** 整笔覆盖草稿：正文与图片引用一起写，避免两次请求之间出现「正文新、图片旧」。 */
export async function saveDraft(sessionId: string, draft: SessionDraftPayload): Promise<Result<void>> {
  return http.put<unknown, Result<void>>(draftPath(sessionId), {
    text: draft.text,
    images: draft.images.map(image => ({id: image.id, name: image.name})),
  });
}

/**
 * 关闭窗口前的最后一次写。
 *
 * <p>为什么单独走原生 fetch：页面一开始卸载，axios 的请求就会被取消；
 * {@code keepalive} 是浏览器唯一承诺「页面走了也把请求发完」的开关。</p>
 */
export function flushDraft(sessionId: string, draft: SessionDraftPayload): void {
  try {
    // 凭证与 401 重放统一由 authFetch 负责：这条路径不经过 axios 拦截器，fetch 是裸的。
    void authFetch(`${getApiBaseUrl()}${draftPath(sessionId)}`, {
      method: 'PUT',
      keepalive: true,
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({
        text: draft.text,
        images: draft.images.map(image => ({id: image.id, name: image.name})),
      }),
    }).catch((error) => {
      console.error('关闭前保存草稿失败:', error);
    });
  } catch (error) {
    console.error('关闭前保存草稿失败:', error);
  }
}

/** 上传一张草稿图片：服务端落盘并回权威 id，之后正文与发送都只引用这个 id。 */
export async function uploadDraftImage(sessionId: string, file: File): Promise<Result<DraftImageRef>> {
  const form = new FormData();
  form.append('image', file, file.name);
  return http.post<unknown, Result<DraftImageRef>>(
    `/session/${encodeURIComponent(sessionId)}/draft/images`, form);
}

/** 删一张草稿图片：用户从输入区移除时调用，字节也要一并删（张数上限数的是磁盘）。 */
export async function deleteDraftImage(sessionId: string, imageId: string): Promise<Result<void>> {
  return http.delete<unknown, Result<void>>(
    `/session/${encodeURIComponent(sessionId)}/draft/images/${encodeURIComponent(imageId)}`);
}

/**
 * 上传一个文档或纯文本附件：服务端落盘并回权威 id，绝不回传宿主磁盘路径。
 *
 * @param sourcePath `@` 引用工作区文件时的相对工作区路径：只写进附件元数据供模型定位，
 *                   绝对路径与上跳路径由服务端丢弃
 */
export async function uploadSessionAttachment(sessionId: string, file: File, sourcePath?: string): Promise<Result<SessionAttachmentRef>> {
  const form = new FormData();
  form.append('file', file, file.name);
  if (sourcePath) {
    form.append('sourcePath', sourcePath);
  }
  return http.post<unknown, Result<SessionAttachmentRef>>(
    `/session/${encodeURIComponent(sessionId)}/attachments`, form);
}

/**
 * 取回一张草稿图片的字节并包成 {@code File}。
 *
 * <p>用例：编辑待发送消息时，队列接口只收 multipart 文件，而前端手里只有草稿图片引用。
 * 字节的权威在服务端草稿，所以在这里取回来，不在前端留第二份。</p>
 *
 * @returns 取不到（网络失败 / 图已被清）时返回 null，由调用方跳过该图
 */
export async function fetchDraftImageFile(sessionId: string, image: DraftImageRef): Promise<File | null> {
  try {
    const response = await authFetch(draftImageUrl(sessionId, image.id));
    if (!response.ok) {
      console.warn('读取草稿图片失败: id=' + image.id + ', status=' + response.status);
      return null;
    }
    const blob = await response.blob();
    return new File([blob], image.name || 'image', {type: blob.type || 'image/png'});
  } catch (error) {
    console.warn('读取草稿图片失败: id=' + image.id, error);
    return null;
  }
}

/**
 * 草稿图片的浏览地址（`<img src>` 直接用）。
 *
 * <p>乐观气泡也用它而不是本地 objectURL：本地地址会随输入区清空被 revoke，
 * 气泡随即裂图；服务端地址跨对账一直有效。</p>
 *
 * <p>凭证由 {@link mediaUrl} 统一附加：{@code <img>} 无法自定义请求头，查询参数是唯一的传递方式。</p>
 */
export function draftImageUrl(sessionId: string, imageId: string): string {
  return mediaUrl(`/session/${encodeURIComponent(sessionId)}/draft/images/${encodeURIComponent(imageId)}`);
}

/** 会话统一附件的访问地址（`<img src>` 展示图片附件或下载使用）。 */
export function sessionAttachmentUrl(sessionId: string | number, attachmentId: string): string {
  return mediaUrl(`/session/${encodeURIComponent(String(sessionId))}/attachments/${encodeURIComponent(attachmentId)}`);
}
