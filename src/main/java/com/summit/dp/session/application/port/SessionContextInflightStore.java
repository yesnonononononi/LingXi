package com.summit.dp.session.application.port;

import com.summit.core.conversation.message.Message;

import java.util.List;
import java.util.Optional;

/**
 * 运行中会话模型上下文的增量预写日志（WAL）端口。
 *
 * <p>与 {@link SessionContextStore} 的职责边界：本端口只保存「运行中尚未提交到
 * {@code session_context}」的轮末增量上下文（{@code inflight-<executionId>.jsonl}），
 * 用于进程崩溃重启后尽量挽回已完成轮次的上下文，不做事务引用、不替代正式正文。</p>
 */
public interface SessionContextInflightStore {

    /**
     * 以临时文件 + 原子改名的方式重写整份运行中基线。
     *
     * @param sessionId   会话标识
     * @param executionId 执行标识
     * @param messages    完整消息列表
     */
    void rewrite(long sessionId, String executionId, List<Message> messages);

    /**
     * 向已有运行中文件尾部追加本轮新增消息。
     *
     * @param sessionId     会话标识
     * @param executionId   执行标识
     * @param deltaMessages 本轮新增消息列表
     * @return 目标文件存在且追加成功返回 {@code true}；文件不存在返回 {@code false}（调用方应降级重写）
     */
    boolean append(long sessionId, String executionId, List<Message> deltaMessages);

    /**
     * 容错读取运行中文件，用于崩溃恢复。
     *
     * <p>最后一条非空行在崩溃时可能被截断成半行 JSON：实现应丢弃该残行并保留之前完整行；
     * 若中间行损坏则返回空。</p>
     *
     * @param sessionId   会话标识
     * @param executionId 执行标识
     * @return 解析到的有效消息列表；不存在、空文件或中间行损坏返回空
     */
    Optional<List<Message>> readTolerant(long sessionId, String executionId);

    /**
     * 删除指定执行的运行中 WAL 及其残留临时文件。
     *
     * @param sessionId   会话标识
     * @param executionId 执行标识
     */
    void delete(long sessionId, String executionId);

    /**
     * 删除指定会话下所有运行中 WAL 及残留临时文件（不影响已提交的正式上下文正文）。
     *
     * @param sessionId 会话标识
     */
    void deleteAllForSession(long sessionId);
}
