/**
 * 图片动作的跨进程契约（复制到剪贴板）。
 *
 * <p>渲染层负责取字节，主进程负责写剪贴板 —— 这件事只有主进程能做。另存走统一保存通道
 * （`saveUserFile`），不在这里再开一份。</p>
 */

/** 复制结果。 */
export interface ImageCopyResult {
  ok: boolean;
  /** 失败原因（中文业务文案，可直接给用户看）。 */
  error?: string;
}

/** 渲染层的图片动作通道（Web 端为 undefined，调用方需判空）。 */
export interface DesktopImageAPI {
  copy: (bytes: ArrayBuffer) => Promise<ImageCopyResult>;
}
