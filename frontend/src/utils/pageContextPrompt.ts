import type {ChatInputPageContext} from '../types/chatInputCommands';

/**
 * 将浏览器页面上下文与用户输入正文拼装为发送给 Agent 的完整提示词。
 */
export function composePageContextPrompt(context: ChatInputPageContext, userText: string): string {
  const title = context.title.trim() || context.url;
  const url = context.url;
  const text = userText.trim();
  const selection = context.selectionText?.trim();

  if (selection) {
    return text
      ? `针对页面【${title}】(${url}) 中选中的内容：\n> ${selection}\n\n需求：${text}`
      : `针对页面【${title}】(${url}) 中选中的内容：\n> ${selection}\n\n请结合页面上下文进行分析并提出修改建议。`;
  }
  return text
    ? `针对页面【${title}】(${url})，需求如下：\n${text}`
    : `针对页面【${title}】(${url})，请分析当前页面并提出优化与修改建议。`;
}
