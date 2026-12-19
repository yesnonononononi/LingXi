package com.summit.dp.workflow.application.memory;

/**
 * 设置页「记忆」分栏展示的用户级长期记忆快照。
 *
 * @param content   磁盘原文（文件不存在或不可读时为空串）
 * @param tokens    按当前估算口径算出的正文 token 用量
 * @param maxTokens 生效的高水位上限
 */
public record UserMemoryVO(String content, int tokens, int maxTokens) {
}
