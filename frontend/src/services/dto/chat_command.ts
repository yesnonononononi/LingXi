import type {ChatInputSchema} from '../../types/chatInputSchema';

export interface ChatCommand {
  input: string;
  messageId?: string;
  sessionId?: number | string | null;
  workDir: string,
  cwd?: string | null,
  /* 工作空间 ID 是后端雪花标识：19 位整数超出 JS 安全整数，
   * 只能整串传递，走 Number() 会静默改号，这里用 toServerId 归一成十进制字符串。 */
  workspaceId: string | number | null,
  /* 单 Agent 身份由会话行的 executor_agent_id 承载，请求不再下发；团队会话取指挥者。 */
  agentId?: string | number | null,
  /* 本轮是否为 `/plan` 单轮指令：true = 本轮只读并允许出计划，缺省 false。 */
  plan: boolean,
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
   * 本次发送的结构化输入 Schema（代码行评论、图片截取评论等）。
   */
  inputSchemas?: ChatInputSchema[],
  /**
   * 本次发送的幂等键：同一内容的失败重试必须复用同一个值。
   *
   * <p>服务端按它回放已受理的轮次，换键就等于新开一轮，历史里会出现两条相同提问。</p>
   */
  commandId?: string,
  /**
   * 首条命令在新工作树中启动的意图：服务端在受理事务里建出工作树、
   * 把会话的 cwd 迁到新目录并完成草稿转正。
   *
   * <p>只对待发草稿会话成立；服务端是判定方，前端声明意图不等于获准。</p>
   */
  worktree?: { branch: string; createBranch: boolean }
}
