import http from './interceptor';
import type {Result} from './types';
import {getApiBaseUrl, resolveApiUrl} from '../utils/apiConfig';
import {appendAccessToken, withAuthHeaders} from '../utils/apiToken';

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
    // 凭证必须先取到手再加头：这条路径不经过 axios 拦截器，fetch 是裸的。
    void withAuthHeaders({'Content-Type': 'application/json'}).then((headers) => fetch(
      `${getApiBaseUrl()}${draftPath(sessionId)}`,
      {
        method: 'PUT',
        keepalive: true,
        headers,
        body: JSON.stringify({
          text: draft.text,
          images: draft.images.map(image => ({id: image.id, name: image.name})),
        }),
      },
    ));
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
    const response = await fetch(draftImageUrl(sessionId, image.id), {headers: await withAuthHeaders()});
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
 * <p>带 {@code access_token}：{@code <img>} 无法自定义请求头，而后端对媒体接口同样要求鉴权，
 * 这是浏览器语义下唯一的传递方式。</p>
 */
export function draftImageUrl(sessionId: string, imageId: string): string {
  return appendAccessToken(resolveApiUrl(
    `/session/${encodeURIComponent(sessionId)}/draft/images/${encodeURIComponent(imageId)}`));
}
