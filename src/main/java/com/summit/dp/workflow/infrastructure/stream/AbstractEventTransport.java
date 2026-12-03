package com.summit.dp.workflow.infrastructure.stream;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 事件传输的公共骨架：连接注册表、分桶投递、写失败摘流、停机收尾。
 *
 * <p><b>为什么用模板方法而不是 AOP</b>：本类收敛的是「连接生命周期」这一真实共有职责，
 * 而不是业务语义。增强逻辑（归属解析、展示顺序、错误文案）一律留在 {@code AgentEventListener}，
 * 传输实现拿到的载荷已是成品，因此子类之间<b>没有可重复的业务逻辑</b>，
 * 不需要代理层再织入一遍。</p>
 *
 * <p><b>子类只需实现两个动作</b>：怎么往一条连接里写、写失败怎么收尾。
 * 其余（分桶、摘流、空桶回收、停机拒绝）全部在此固定，保证各通道失败语义一致。</p>
 *
 * <p><b>为什么写失败要摘流</b>：客户端断开后容器未必立刻回调错误，继续对它写入只会每轮重复失败；
 * 摘掉这一条，其余连接不受影响。会话状态另有历史接口兜底，丢一帧不影响正确性。</p>
 *
 * @param <T> 具体连接类型（SSE 为 {@code SseEmitter}，WebSocket 为 {@code WebSocketSession}）
 */
@Slf4j
public abstract class AbstractEventTransport<T> implements AgentEventTransport {

    /** 订阅注册表：rootSessionId → 该根会话（含其全部子会话）的所有活跃连接。 */
    private final Map<Long, Set<T>> connectionsByRootSession = new ConcurrentHashMap<>();

    /**
     * 停机标记：由子类在容器关闭时机置位，进程退出期间不再清除。
     * 置位后拒绝登记新连接并立即收尾，防止停机窗口内新连接卡住优雅停机。
     */
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    /**
     * 往单条连接写出一帧。
     *
     * <p>实现应<b>直接抛出</b>失败（不要自行吞掉）：摘流与收尾由 {@link #dispatch} 统一处理，
     * 否则各通道的失败语义会分叉。</p>
     *
     * @param connection 目标连接
     * @param eventName  事件名（框架事件取 {@code Event.type()}，业务事件由调用方给出）
     * @param data       载荷；序列化交给各实现自身的转换器
     * @throws Exception 写入失败
     */
    protected abstract void write(T connection, String eventName, Object data) throws Exception;

    /**
     * 写失败后的收尾：SSE 用 {@code completeWithError}，WebSocket 用关闭会话。
     *
     * @param connection 已判定不可用的连接
     * @param cause      失败原因
     */
    protected abstract void onWriteFailure(T connection, Exception cause);

    /**
     * 静默关闭一条连接（停机、主动收尾）。
     *
     * @param connection 目标连接；实现须自行容忍 null 与重复关闭
     */
    protected abstract void closeQuietly(T connection);

    /**
     * 该连接的日志描述，用于排障。
     *
     * @param connection 目标连接
     * @return 供日志输出的连接标识
     */
    protected String describe(T connection) {
        return String.valueOf(connection);
    }

    /**
     * 登记一条连接。
     *
     * <p><b>顺序不可反</b>：调用方必须先登记再发就绪帧。客户端收到就绪即代表连接已在桶里，
     * 「等就绪再提交发送」的正确性完全建立在这个顺序上；反过来则存在
     * 「已收到就绪、事件却还投不进来」的窗口。</p>
     *
     * @param rootSessionId 根会话 ID
     * @param connection    待登记连接
     * @return {@code true} 表示登记成功；{@code false} 表示处于停机中，调用方应直接关闭该连接
     */
    protected boolean register(long rootSessionId, T connection) {
        if (shuttingDown.get()) {
            return false;
        }
        connectionsByRootSession.computeIfAbsent(rootSessionId, key -> new CopyOnWriteArraySet<>())
                .add(connection);
        if (shuttingDown.get()) {
            // 登记与停机并发：停机可能刚擦过这条连接，回滚以免遗留。
            remove(rootSessionId, connection);
            return false;
        }
        return true;
    }

    /**
     * 原子「移除连接 + 回收空桶」。
     *
     * <p>仅当桶空时才删 key，避免把仍有活跃连接的桶连带删掉（后续投递会静默丢事件）；
     * {@code compute} 按键加锁，同时关掉「断开回调与并发登记之间误删新桶」的竞态。幂等。</p>
     *
     * @param rootSessionId 根会话 ID
     * @param connection    待移除连接
     */
    protected void remove(long rootSessionId, T connection) {
        connectionsByRootSession.compute(rootSessionId, (key, existing) -> {
            if (existing == null) {
                return null; // 桶已被回收，本次移除无事可做。
            }
            existing.remove(connection);
            return existing.isEmpty() ? null : existing;
        });
    }

    /**
     * 分桶投递：遍历该根会话的全部连接逐条写出，任一条失败即摘流并收尾，不影响其余连接。
     *
     * <p>没有活跃订阅时静默忽略：前端可能尚未建连，或已切走待回查历史。</p>
     *
     * @param rootSessionId 路由用根会话
     * @param eventName     事件名
     * @param data          已组装完成的载荷
     */
    protected void dispatch(long rootSessionId, String eventName, Object data) {
        Set<T> bucket = connectionsByRootSession.get(rootSessionId);
        if (bucket == null || bucket.isEmpty()) {
            return;
        }
        for (T connection : bucket) {
            try {
                write(connection, eventName, data);
            } catch (Exception e) {
                // 推送通道是尽力而为，不是可靠投递：终态之后的收尾推送写不出去属每轮常态，只记 DEBUG。
                log.debug("事件发送失败，摘除该连接: rootSessionId={}, event={}, conn={}, error={}",
                        rootSessionId, eventName, describe(connection), causeSummary(e));
                remove(rootSessionId, connection);
                onWriteFailure(connection, e);
            }
        }
    }

    /**
     * 向全部活跃连接投递一次信号帧（心跳）。
     *
     * @param eventName 信号事件名
     * @param data      信号载荷
     */
    protected void dispatchToAll(String eventName, Object data) {
        for (Map.Entry<Long, Set<T>> entry : connectionsByRootSession.entrySet()) {
            for (T connection : entry.getValue()) {
                try {
                    write(connection, eventName, data);
                } catch (Exception e) {
                    // 心跳本身就是死连接探测器：写不出去立刻摘流，不会无限期滞留。
                    log.debug("信号发送失败，摘除该连接: event={}, conn={}, error={}",
                            eventName, describe(connection), causeSummary(e));
                    remove(entry.getKey(), connection);
                    onWriteFailure(connection, e);
                }
            }
        }
    }

    /**
     * 停机收尾：置位停机标记并关闭全部活跃连接。
     *
     * <p>标记一旦置位在本进程内不再清除，后续 {@link #register} 一律拒绝。</p>
     */
    protected void closeAll() {
        shuttingDown.set(true);
        List<T> active = new ArrayList<>();
        for (Long rootSessionId : List.copyOf(connectionsByRootSession.keySet())) {
            Set<T> removed = connectionsByRootSession.remove(rootSessionId);
            if (removed != null) {
                active.addAll(removed);
            }
        }
        for (T connection : active) {
            closeQuietly(connection);
        }
    }

    /**
     * 是否处于停机中。
     *
     * @return 已置位返回 {@code true}
     */
    protected boolean isShuttingDown() {
        return shuttingDown.get();
    }

    /** 当前活跃连接总数，用于可观测性。 */
    @Override
    public int connectedCount() {
        return connectionsByRootSession.values().stream().mapToInt(Set::size).sum();
    }

    /** 断开原因摘要：只取最内层 cause 的类名与消息，避免把整条堆栈写进日志。 */
    protected static String causeSummary(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }
}
