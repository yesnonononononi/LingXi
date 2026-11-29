package com.summit.dp.session.application.service;

import com.summit.core.conversation.message.Message;
import com.summit.dp.execution.application.port.ExecutionActivity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行中执行的「最新轮末模型上下文」只读发布点。
 *
 * <p><b>为什么需要它</b>：{@code session_context} 只在一次 run 收尾时被替换，所以主会话正在跑的时候，
 * 任何「复制上下文起跑」的功能（侧栏聊天）都只能拿到上一轮的上下文。想在运行中拿到当前视图，
 * 不需要落盘 —— 内存里就有一份，缺的只是一个发布点。</p>
 *
 * <p><b>只有轮末的视图才算数</b>：轮末的工具结果已经回填，tool_call 配对才可能齐全；更早的时刻发布，
 * 消费方按配对完备性修剪时会丢掉整个尾部。</p>
 *
 * <p><b>快照不是第二真源</b>：条目只在执行活跃期有意义。执行一旦不活跃（结束、挂起、失败），
 * {@link #find(long)} 就把它当作废并清掉，回落调用方自己的已提交上下文。</p>
 *
 * <p><b>为什么只做结构拷贝</b>：消息对象一经追加就不再原地修改（全仓没有任何 {@code setText}/
 * {@code setToolCalls} 调用），所以复制列表引用即可 —— 主 loop 后续 append 不会渗进已发布的快照。
 * 消费方本来就要把这份列表写成自己的上下文，不需要在这里再深拷贝一次。</p>
 */
@Component
public class ActiveLoopContextRegistry {

    /**
     * 某个会话在某一轮结束时的上下文视图。
     *
     * @param executionId 发布这份快照的执行；活跃性判定与清理都按它对齐
     * @param round       已提交的轮次号（{@code modelAttempts}），供界面说明「继承至第 N 轮」
     * @param messages    该轮结束时的完整模型上下文（不可变列表）
     */
    public record Snapshot(String executionId, int round, List<Message> messages) { }

    /** 会话标识 → 该会话最新轮末快照；每会话只保留一份，新一轮直接覆盖。 */
    private final Map<Long, Snapshot> bySession = new ConcurrentHashMap<>();

    /** 活跃性判据的唯一来源：执行还活着，快照才有资格被继承。 */
    private final ExecutionActivity activity;

    /**
     * @param activity 执行活跃性端口，不能为空
     */
    public ActiveLoopContextRegistry(ExecutionActivity activity) {
        this.activity = activity;
    }

    /**
     * 发布这一轮结束时的上下文。
     *
     * <p>空上下文直接忽略：它说明这一轮还没有任何模型可见内容，没有继承价值，
     * 更不能把上一条可用快照覆盖成空。</p>
     *
     * @param sessionId   会话标识
     * @param executionId 执行标识
     * @param round       已提交的轮次号
     * @param messages    轮末上下文
     */
    public void publish(long sessionId, String executionId, int round, List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        bySession.put(sessionId, new Snapshot(executionId, round, List.copyOf(messages)));
    }

    /**
     * 读取该会话最新的活跃快照。
     *
     * @param sessionId 会话标识
     * @return 执行仍活跃时返回快照；否则顺手清掉并返回空（挂起、结束、异常收尾都靠这条判据收口，
     *         不依赖钩子一定会被调用）
     */
    public Optional<Snapshot> find(long sessionId) {
        Snapshot snapshot = bySession.get(sessionId);
        if (snapshot == null) {
            return Optional.empty();
        }
        if (!activity.isActive(snapshot.executionId())) {
            evict(sessionId, snapshot.executionId());
            return Optional.empty();
        }
        return Optional.of(snapshot);
    }

    /**
     * 清掉指定执行发布的快照。
     *
     * <p>只清自己那一份：上一轮执行的收尾回调晚于下一轮发布时，不能把新一轮的快照一起抹掉。</p>
     *
     * @param sessionId   会话标识
     * @param executionId 执行标识
     */
    public void evict(long sessionId, String executionId) {
        bySession.computeIfPresent(sessionId,
                (key, snapshot) -> snapshot.executionId().equals(executionId) ? null : snapshot);
    }
}
