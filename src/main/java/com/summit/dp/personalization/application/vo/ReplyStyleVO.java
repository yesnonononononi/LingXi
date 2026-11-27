package com.summit.dp.personalization.application.vo;

/**
 * 回复风格预设模板：提交值、展示文案与可填充正文一起下发，
 * 前端选中即把 {@code content} 填进风格输入框，用户可继续编辑。
 */
public record ReplyStyleVO(String value, String label, String content) {}
