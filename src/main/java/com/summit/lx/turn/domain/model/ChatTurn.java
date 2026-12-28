package com.summit.lx.turn.domain.model;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * 业务轮次（充血模型）：业务上最权威的「用户单次请求」记录。
 *
 * <p><b>为什么不复用框架 execution</b>：execution 的语义是「运行时快照记录，提供可回滚能力」，
 * 业务只该读它。而「这次请求受理了吗、用的哪个模型、花了多少 token、多久」是业务事实，
 * 必须在框架执行还不存在时就已存在（受理即落库）。把业务事实塞进框架表，会派生出一串
 * 补丁：抢在框架建行前预插、再为那行收口终态、把展示字段写进别人的表。</p>
 *
 * <p><b>状态变更一律经领域方法</b>，非法转移明确报错（不静默纠正）。特别是：</p>
 * <ul>
 *   <li>终态**不可改写** —— 重复收到同一终态通知是幂等的（只补齐用量），
 *       但试图把终态改成另一种终态会抛异常，避免"后续通知失败把已保存的终态改掉"；</li>
 *   <li>{@code startedAt} **只在首次设置**（恢复不重置），保证「总历时」从第一次开始算；</li>
 *   <li>用量为**覆盖**语义且 {@code null} 不覆盖已知值 —— 同一执行重复保存不得翻倍。</li>
 * </ul>
 */
@Builder
@Getter
public class ChatTurn {

    private final Long id;
    @Builder.Default
    private Long version = 1L;
    public void acceptPersistedVersion(long next) { this.version = next; }

    private final Long sessionId;
    /** 发起本次子 Agent 委派的主轮次；普通用户提问为 {@code null}。 */
    private final Long parentTurnId;
    /** 关联的框架执行 ID；受理时还不知道，执行创建后回填。 */
    private Long executionId;
    private ChatTurnStatus status;
    /** 本轮实际使用的模型名称快照（受理时从业务自己解析出的配置写入，不回读框架对象）。 */
    private String modelName;
    /** 本轮实际使用的模型提供方快照。 */
    private String modelProvider;
    /** 本轮思考强度档位快照；{@code null} = 该轮早于本字段落库。 */
    private String reasoningEffort;
    /** 本轮受理时生效的会话目标 ID；{@code null} = 本轮没有目标（或早于本字段落库）。 */
    private Long goalId;
    /** 已采集输入 token；{@code null} = 未知，与 0（确实为 0）严格区分。 */
    private Long inputTokenCount;
    private Long outputTokenCount;
    private Long totalTokenCount;
    /** 缓存命中属于输入明细，不额外计入总量；null 表示未知。 */
    private Long cacheTokens;
    /** 推理属于输出明细，不额外计入总量；null 表示未知。 */
    private Long reasoningTokens;
    /** 模型调用累计墙钟（毫秒），跨 loop round 求和；null = 未知。 */
    private Long modelMillis;
    /** 首个 loop round 的首 token 延迟（毫秒）；null = 非流式/未采集，聚合时跳过。 */
    private Long firstTokenMillis;
    /** 纯生成时长累计（毫秒，每轮 output − 该轮 TTFT）；null = 未知。 */
    private Long generationMillis;
    /** 参与计时的 loop round 数；null = 未知。 */
    private Integer modelRoundCount;
    /** 首次开始执行时间（取框架 onStart 时刻）；未真正开始为 {@code null}。 */
    private Instant startedAt;
    /** 进入终态的时间；未结束为 {@code null}。 */
    private Instant completedAt;
    /**
     * 面向用户的失败原因；仅 {@link ChatTurnStatus#FAILED} 时渲染。
     *
     * <p>失败是**轮次的属性**，不是一轮对话里的一条消息 —— 此前把失败伪装成一条
     * {@code type='ERROR'} 的消息塞进时间轴，既污染了消息列表，也让同一个状态存在两处。</p>
     */
    private String errorReason;
    /**
     * 面向用户的轮次提示（保留输入、外部代理会话重建等）。
     *
     * <p>与 {@link #errorReason} 分列：提示在成功轮次也要说，失败原因只在 {@code FAILED} 时渲染。
     * 共列存放就只能靠展示层按标记切文本，切错一个字提示就没了。</p>
     */
    private String notice;
    /**
     * 本轮正文锚定的模型响应身份；{@code null} = 未锚定，正文按「数值最大的模型响应」推断。
     *
     * <p><b>为什么要有这条事实</b>：正文归属靠结构推断（无工具请求 + 收尾响应 + 轮次完成），
     * 而「内部收尾类注入」（wiki 沉淀轻提醒）会在同一轮次里续跑出一条第 responseId 更大的回复，
     * 把真正的结论挤出正文位。合成用户消息只活在运行时上下文里，不落库，
     * 视图层过去无从区分 —— 这一列就是那条边界事实。
     *
     * <p>写入只有一条路径：{@code ChatTurnRepository#lockBodyAnchor} 的条件更新（一轮只写一次，
     * {@code IS NULL} 保证幂等），**不设清除路径**。锚一旦落下，本轮正文就固定，
     * 其后的内部续跑回复只算过程文本。
     */
    private String bodyAnchorResponseId;
    /** 受理时刻。 */
    private final Instant createdAt;
    private Instant updatedAt;

    /**
     * 命令受理身份：发送 / 重发入口的 commandId 与其请求摘要。
     *
     * <p><b>为什么落在轮次而不是另开受理表</b>：轮次在「接受请求」那一刻落库，本来就是
     * 这次请求的权威记录；{@code commandId} 唯一索引直接把它变成幂等键 ——
     * 同 ID 重试命中同一行就能查回首次结果，不必再维护一张与轮次一一对应的旁表。</p>
     *
     * <p>子 Agent 委派轮次与恢复过程不携带命令身份，两列均为 {@code null}。</p>
     */
    private String commandId;
    private String commandDigest;

    /**
     * 分叉来源轮次；{@code null} = 用户真实发生的轮次，非 {@code null} = 由「分叉自该轮」复制而来。
     *
     * <p>不可变：复制关系在创建时确定，之后不会再改。用途有两个 —— 全库用量对账据此跳过复制行
     * （否则同一笔消耗被算两遍），排查时也能直接看出这一轮是从哪儿分出来的。</p>
     */
    private final Long branchSourceTurnId;

    /**
     * 绑定命令受理身份。
     *
     * <p><b>只在受理时调用一次</b>：受理后改绑会让「同 commandId 查回首次结果」指向另一个轮次，
     * 幂等就失效了。重复绑定同一 commandId 是幂等的（不覆盖摘要）。</p>
     */
    public void attachCommand(String commandId, String digest) {
        if (commandId == null || commandId.isBlank()) {
            return;
        }
        if (this.commandId != null && !this.commandId.equals(commandId)) {
            throw new IllegalStateException("轮次已绑定其他命令身份，不允许改绑: turnId=" + id
                    + ", existing=" + this.commandId + ", incoming=" + commandId);
        }
        this.commandId = commandId;
        if (this.commandDigest == null) {
            this.commandDigest = digest;
        }
    }

    /** 摘要是否匹配；{@code null} 摘要视为不匹配（要求显式一致）。 */
    public boolean matchesCommandDigest(String digest) {
        return this.commandDigest != null && this.commandDigest.equals(digest);
    }

    /**
     * 受理一次请求：轮次在「接受请求」那一刻就以 ACCEPTED 落库，此时框架执行可能还不存在。
     *
     * @param snapshot 受理时的完整快照（模型 / 目标），全部随本轮落库
     */
    public static ChatTurn accept(long id, long sessionId, Long parentTurnId, TurnAcceptSnapshot snapshot) {
        TurnAcceptSnapshot accepted = snapshot == null ? TurnAcceptSnapshot.plain(null) : snapshot;
        TurnModelSnapshot model = accepted.model();
        return ChatTurn.builder()
                .id(id)
                .sessionId(sessionId)
                .parentTurnId(parentTurnId)
                .status(ChatTurnStatus.ACCEPTED)
                .modelName(model.modelName())
                .modelProvider(model.modelProvider())
                .reasoningEffort(model.reasoningEffort())
                .goalId(accepted.goalId())
                .createdAt(Instant.now())
                .build();
    }

    /**
     * 回填框架执行 ID。
     *
     * <p>允许重复回填同一个值（幂等）；但**不允许改绑**到另一个执行 —— 一轮一次执行，
     * 改绑意味着归属错乱，宁可报错也不要静默把统计挪到别的执行上。</p>
     */
    public void attachExecution(Long executionId) {
        if (executionId == null) {
            return;
        }
        if (this.executionId != null && !this.executionId.equals(executionId)) {
            throw new IllegalStateException("轮次已关联执行，不允许改绑: turnId=" + id
                    + ", existing=" + this.executionId + ", incoming=" + executionId);
        }
        this.executionId = executionId;
    }

    /**
     * 标记开始执行（框架 onStart）。
     *
     * <p>{@code startedAt} 只在首次设置：恢复执行会再次触发本方法，若覆盖就把「总历时」
     * 算成了「本次恢复之后的耗时」。</p>
     */
    public void markRunning(Instant startedAt) {
        requireNotTerminal("开始执行");
        if (status != ChatTurnStatus.ACCEPTED && status != ChatTurnStatus.WAITING
                && status != ChatTurnStatus.RUNNING) {
            throw new IllegalStateException("轮次状态 " + status + " 不允许转为 RUNNING: turnId=" + id);
        }
        this.status = ChatTurnStatus.RUNNING;
        if (this.startedAt == null && startedAt != null) {
            this.startedAt = startedAt;
        }
    }

    /**
     * 标记等待（框架 SUSPENDED）。挂起不是终态：不写 {@code completedAt}。
     *
     * <p><b>刻意不限制来源状态</b>：命令审批「批准后继续」会把执行从 RUNNING 再推回 SUSPENDED，
     * 框架会**再次**发出挂起信号，此时轮次已是 WAITING —— 若要求「必须从 RUNNING 转来」，
     * 这条正常路径会抛异常。挂起是可逆的中间态，重复标记天然幂等，不需要额外校验。</p>
     */
    public void markWaiting() {
        requireNotTerminal("挂起");
        this.status = ChatTurnStatus.WAITING;
    }

    public void markCompleted(Long inputTokens, Long outputTokens, Long totalTokens, Instant completedAt) {
        finish(ChatTurnStatus.COMPLETED, inputTokens, outputTokens, totalTokens, completedAt);
    }

    public void markFailed(Long inputTokens, Long outputTokens, Long totalTokens, Instant completedAt) {
        finish(ChatTurnStatus.FAILED, inputTokens, outputTokens, totalTokens, completedAt);
    }

    public void markCancelled(Long inputTokens, Long outputTokens, Long totalTokens, Instant completedAt) {
        finish(ChatTurnStatus.CANCELLED, inputTokens, outputTokens, totalTokens, completedAt);
    }

    /**
     * 记下一条面向用户的轮次提示。
     *
     * <p>提示以自身标记开头（如 {@code 待处理输入已保留：}），同标记的旧提示被本次替换而不再堆叠。</p>
     *
     * @param notice 含标记的完整提示文案
     */
    public void recordNotice(String notice) {
        if (notice == null || notice.isBlank()) return;
        int colon = notice.indexOf('：');
        String marker = colon < 0 ? notice : notice.substring(0, colon + 1);
        String original = this.notice == null ? "" : this.notice;
        int at = original.indexOf(marker);
        if (at >= 0) original = original.substring(0, at).stripTrailing();
        this.notice = original.isBlank() ? notice : original + "\n" + notice;
    }


    /**
     * 记下面向用户的失败原因。
     *
     * <p><b>刻意不改状态</b>：状态由框架生命周期信号驱动（终态通知会把它置为 FAILED），
     * 这里只负责把「为什么失败」留在轮次上 —— 两个来源各管一件事，不会互相覆盖。</p>
     *
     * <p>空文案不覆盖已有值；非 FAILED 的轮次即使残留了原因也不会被渲染
     * （渲染条件由展示层按 {@code status} 判定，所以残留无害）。</p>
     */
    public void recordFailureReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return;
        }
        this.errorReason = reason.trim();
    }

    /**
     * 覆盖写入已采集用量。
     *
     * <p><b>覆盖而非累加</b>：框架的用量本身就是跨轮累加的结果，再累加一次会把同一执行算两遍
     * （resume 后终态事件会重发，重复触发是常态）。</p>
     *
     * <p>{@code null} 不覆盖已知值：未采集到 ≠ 0，也绝不能用「未知」把已经采集到的数字抹掉。</p>
     */
    public void refreshUsage(Long inputTokens, Long outputTokens, Long totalTokens,
                             Long cacheTokens, Long reasoningTokens) {
        if (inputTokens != null) {
            this.inputTokenCount = inputTokens;
        }
        if (outputTokens != null) {
            this.outputTokenCount = outputTokens;
        }
        if (totalTokens != null) {
            this.totalTokenCount = totalTokens;
        }
        if (cacheTokens != null) {
            this.cacheTokens = cacheTokens;
        }
        if (reasoningTokens != null) {
            this.reasoningTokens = reasoningTokens;
        }
    }

    /**
     * 覆盖写入已采集的模型时序（模型用时 / 首 token / 轮数）。
     *
     * <p><b>覆盖而非累加</b>：终态事件带的是该执行的最终累计值，resume 后会再发一次，
     * 重复触发是常态，累加会把同一执行算两遍。</p>
     *
     * <p>{@code null} 不覆盖已知值：非流式的 {@code firstTokenMillis} 恒为 null，
     * 绝不能拿「没有首 token」去抹掉别的已知数字；数值未知与 0 严格区分。</p>
     */
    public void refreshTiming(Long modelMillis, Long firstTokenMillis, Long generationMillis,
                              Integer modelRoundCount) {
        if (modelMillis != null) {
            this.modelMillis = modelMillis;
        }
        if (firstTokenMillis != null) {
            this.firstTokenMillis = firstTokenMillis;
        }
        if (generationMillis != null) {
            this.generationMillis = generationMillis;
        }
        if (modelRoundCount != null) {
            this.modelRoundCount = modelRoundCount;
        }
    }

    private void finish(ChatTurnStatus target, Long inputTokens, Long outputTokens,
                        Long totalTokens, Instant completedAt) {
        if (status != null && status.isTerminal()) {
            if (status == target) {
                // 幂等：重复的终态通知只补齐用量，绝不改写状态与结束时间。
                refreshUsage(inputTokens, outputTokens, totalTokens, null, null);
                return;
            }
            throw new IllegalStateException("轮次已是终态 " + status + "，不允许改写为 " + target
                    + ": turnId=" + id);
        }
        this.status = target;
        if (completedAt != null) {
            this.completedAt = completedAt;
        }
        refreshUsage(inputTokens, outputTokens, totalTokens, null, null);
    }

    private void requireNotTerminal(String action) {
        if (status != null && status.isTerminal()) {
            throw new IllegalStateException("轮次已进入终态 " + status + "，不允许再" + action
                    + ": turnId=" + id);
        }
    }
}
