/**
 * 历史重发请求：改写一条历史提问后重跑，附件按「保留哪些、新增哪些」表达。
 *
 * <p>附件身份统一是会话附件标识（图片、Office 文档与纯文本同在一层），
 * 正文里内嵌 base64 或外链地址的旧格式图片没有标识，无从编辑，服务端会明确拒绝。</p>
 */
export interface ResendCommand extends Partial<ResendAttachmentEdit> {
  sessionId: number | string;
  messageId: string;
  input: string;
}

/**
 * 重发时对附件的编辑结果：保留哪些原附件、本次新选哪些文件。
 *
 * <p>{@code keepAttachmentIds} 给空数组表示原附件全部移除；整个字段不给表示原附件不动 ——
 * 两种含义必须分开，把「不动」当成「全删」会删掉用户原本的附件。</p>
 */
export interface ResendAttachmentEdit {
  keepAttachmentIds: string[];
  /** 本次新增的文件（图片与文档共用同一个字段，类别由服务端按白名单判定）。 */
  attachments: File[];
}
