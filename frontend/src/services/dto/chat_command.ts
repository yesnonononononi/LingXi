import type {SubmitMode} from '../../types/chat';

export interface ChatCommand {
  input: string;
  messageId?: string;
  sessionId?: number | string | null;
  workDir: string,
  modelId: string | number,
  /* 工作空间 ID 与 Agent ID 都是后端雪花标识：19 位整数超出 JS 安全整数，
   * 只能整串传递，走 Number() 会静默改号，这里用 toServerId 归一成十进制字符串。 */
  workspaceId: string | number | null,
  /* 直接指定单个 Agent 聊天时的 Agent ID；团队模式无需传（由编排器取指挥者）。 */
  agentId: string | number | null,
  /* 本次发送意图：AUTO / PLAN / ASK，决定只读收口与工具裁剪。 */
  mode: SubmitMode,
  /**
   * 会话草稿里已上传图片的 id。
   *
   * <p>图片在上传时就已落到服务端草稿，请求只带 id：不再把几 MB 的字节重新传一遍，
   * 也让「界面上的图」与「服务端记的图」是同一批。</p>
   */
  draftImageIds?: string[],
  imageUrl?: string[],
  /**
   * 本次发送引用的会话文档/文本附件 id（上传接口返回，发送时在服务端提取全文内联）。
   */
  attachmentIds?: string[],
  /**
   * 本次发送的幂等键：同一内容的失败重试必须复用同一个值。
   *
   * <p>服务端按它回放已受理的轮次，换键就等于新开一轮，历史里会出现两条相同提问。</p>
   */
  commandId?: string
}
