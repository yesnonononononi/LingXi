export interface ChatCommand {
  input: string;
  messageId?: string;
  sessionId?: number | string | null;
  workDir: string,
  modelId: string | number,
  workspaceId: number,
  /* 直接指定单个 Agent 聊天时的 Agent ID；团队模式无需传（由编排器取指挥者）。 */
  agentId: number,
  requirePlan: boolean,
  /**
   * 会话草稿里已上传图片的 id。
   *
   * <p>图片在上传时就已落到服务端草稿，请求只带 id：不再把几 MB 的字节重新传一遍，
   * 也让「界面上的图」与「服务端记的图」是同一批。</p>
   */
  draftImageIds?: string[],
  imageUrl?: string[]
}
