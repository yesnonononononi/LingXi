/**
 * 行评论送审的类型契约。
 *
 * <p>字段与后端 {@code LineReviewRequest} 一一对应：一个文件 + 该文件上的若干段评论。
 * 不送行内容——代码由后端读盘取真值，界面快照可能已经过期。</p>
 */

/**
 * 评论锚定的行区间：两端都从 1 起、都含在内。
 *
 * <p>「这块删掉」这类要求以块为单位，只记一个行号时模型只看得到一行 ——
 * 于是把「删掉这一块」执行成「删掉这一行」。单行评论就是 {@code start === end}。</p>
 */
export interface LineCommentRange {
  start: number;
  end: number;
}

/** 一条待发送的行评论：锚定一段区间，`comment` 是用户输入原文。 */
export interface LineCommentDraft extends LineCommentRange {
  comment: string;
}

/** 送审入参。 */
export interface LineReviewPayload {
  sessionId: string | number;
  /** 文件路径：本机绝对路径，或相对会话工作目录的路径。 */
  path: string;
  comments: LineCommentDraft[];
}

/**
 * 送审目标会话。
 *
 * <p>面板只需要 id 与显示名，不引入整条 {@code ChatSession}：把整对象传进组件会让
 * 面板与侧栏列表的形状绑死，列表字段一改面板就得跟着改。</p>
 */
export interface LineReviewSessionOption {
  id: string | number;
  name: string;
}

/** 送审回执：失败必须带回一句能直接展示的原因。 */
export interface LineReviewSubmitResult {
  ok: boolean;
  /** `ok=false` 时的用户文案；成功时为空串。 */
  message: string;
}
