package com.summit.lx.execution.application.service;

/**
 * 执行状态实际迁移时发布（与检查点同事务）。
 *
 * <p>订阅方一律按提交后回调消费：状态没落库就同步内存登记，回滚时登记会留在错误的一侧。</p>
 *
 * @param sessionId   所属会话
 * @param executionId 执行标识
 * @param terminal    本次状态是否终态（COMPLETED / FAILED / CANCELLED）
 */
public record SessionExecutionStateChanged(Long sessionId, String executionId, boolean terminal) { }
