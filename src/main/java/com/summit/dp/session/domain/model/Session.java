package com.summit.dp.session.domain.model;


import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NonNull;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.shared.model.AgentPermissionMode;

import java.time.Instant;
import java.util.List;

/**
 * 会话聚合根。框架对象只在应用层转换，不进入领域与持久化层。
 *
 * <p>本聚合不持有任何执行状态：过程状态（进行中/待恢复/完成/失败/取消）的唯一归属是
 * execution 表，由框架执行循环独占写入；会话展示所需的运行态由查询时组合得出
 * （见 SessionVO 的 runStatus / lastOutcome）。</p>
 */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor
public class Session {

    /**
     * 根会话自身的 {@code rootSessionId} 取值：会话不由任何会话派生。
     */
    public static final long ROOT_SESSION_ID = 0L;
    /** 会话名长度上限（code point）：取自 {@link SessionNameRules#NAME_MAX_CODE_POINTS}，不在这里另起一个数。 */
    public static final int MAX_SESSION_NAME_LENGTH = SessionNameRules.NAME_MAX_CODE_POINTS;

    private final Long id;
    @Builder.Default
    private Long version = 1L;
    @Builder.Default
    private Long historyRevision = 1L;

    public void acceptPersistedVersion(long next) { this.version = next; }
    public void advanceHistoryRevision() { this.historyRevision++; }


    /** 所属根会话 id；{@code 0}（{@link #ROOT_SESSION_ID}）表示自身即根会话。 */
    private final Long rootSessionId;

    /**
     * 本会话所属根会话 id：根会话（{@code root_session_id = 0}）返回自身 id。
     *
     * <p>协作链路（邮箱、窥探、终止）要先确认「目标会话是否属于当前协作」，用的就是这一个口径，
     * 不能在调用方各写一份拆包逻辑。</p>
     */
    public Long ownerRootSessionId() {
        return rootSessionId == null || rootSessionId == ROOT_SESSION_ID ? id : rootSessionId;
    }

    /**
     * 会话归属的 Agent；{@code null}=未绑定 Agent（根会话、外部 ACP 子会话）。
     *
     * <p>本列记的是「这个子会话属于哪个 Agent」：同根同 Agent 可以有多路并行子会话（靠 {@link #seq}
     * 区分），因此它不是唯一反查键 —— 缺省复用时取「最新一路」
     * （{@link com.summit.dp.session.domain.repo.SessionRepository#findByRootAndAgent}）。
     * 这里<b>不是</b>「本会话用哪个 Agent 执行」——那是 {@link #executorAgentId}。</p>
     */
    private Long agentId;

    /**
     * 外部标准 ACP Agent 委派节点标识；{@code null}=非外部 ACP 子会话。
     *
     * <p>与 {@link #agentId} 职责对称但严格正交：本地子会话按 {@code agent_id} 归属、
     * 外部 ACP 子会话按 {@code external_peer_key} 归属，绝不把外部节点 ID 混进
     * {@code agent_id}，也不污染 {@link SessionSource}。</p>
     */
    private final String externalPeerKey;

    /**
     * 同根会话下同 Agent（或同外部 ACP peer）的第几路子会话编号；根会话/非子会话为空。
     *
     * <p>只负责「同根同目标内的展示编号与唯一」，<b>不承担历史身份</b>：真身永远是 {@link #id}。
     * 与 {@link #agentId} / {@link #externalPeerKey} 一起构成子会话唯一索引的两半。</p>
     */
    private Integer seq;

    private String name;

    /**
     * 名字是否仍由系统自动生成（用户手动改名即置 false）。
     *
     * <p>首条消息受理时要拿提问内容改名，判据只能是这一位：靠「名字是不是默认名」去猜，
     * 会把用户自己起的同名会话一起覆盖。</p>
     */
    @Builder.Default
    private boolean nameAuto = true;

    /**
     * 草稿会话的去重键：{@code 'cwd:<hash>'} 或 {@code 'cwd:none'}；非草稿为 {@code null}。
     *
     * <p>会话在用户点「新会话」时就预建入库，同一工作目录只保留一个待发草稿；
     * 首条消息落库时由仓储单语句置回 {@code null}，此后它就是一个普通会话。</p>
     */
    private String draftKey;

    @Builder.Default
    private boolean isRead = true;

    public void changeRead(boolean read) {
        this.isRead = read;
    }

    /**
     * 置顶：用户显式意图，只影响列表排序（后端 ORDER BY 最前一级）。
     *
     * <p>子会话不单独持有置顶，展示时跟随所属根会话（见 {@code SessionPinnedResolver}）——
     * 二级树里出现「父置顶、子不置顶」是自相矛盾的视图，因此子会话在入口就被拒绝设置。</p>
     */
    @Builder.Default
    private boolean isPinned = false;

    /**
     * 置顶/取消置顶。与 {@link #rename} 不同构：它不是会话活动，**不推进 {@code lastActivityTime}**。
     *
     * <p>组内次序按 {@code lastActivityTime} 倒序排，pin 只是最前一级的开关：
     * pin 若顺手把活动时间推到此刻，就会变成「最后被 pin 的排最前」，unpin 后会话也仍被顶在组首，
     * 用户点了下 pin 又取消，位置却再也回不去。</p>
     */
    public void changePinned(boolean pinned) {
        this.isPinned = pinned;
    }

    /** 规范化后的宿主机工作目录绝对路径；{@code null} 表示无工作目录的纯聊天会话。 */
    private String cwd;

    /** 会话级权限档位覆写；{@code null} 表示继承全局默认。 */
    private AgentPermissionMode permissionMode;

    /** 会话级模型配置覆写；{@code null} 表示按 Agent 绑定或全局默认模型解析。 */
    private Long modelId;

    /**
     * 分叉来源会话 id；{@code null}=不是分叉出来的会话。
     *
     * <p>写一次就定：分叉落库时写入源会话，之后不变。侧栏靠它显示分叉标识 ——
     * 会话名里的「（分叉）」后缀是给人看的文案，用户一改名就没了，不能当判据。</p>
     */
    private final Long branchSourceSessionId;

    /**
     * 侧栏聊天依附的来源会话 id；{@code null}=不是侧栏会话。
     *
     * <p>写一次就定。与 {@link #branchSourceSessionId} 分开：分叉是平等副本，侧栏是依附关系
     * —— 删来源会话时必须连带删除侧栏（会话树解析要额外按本列反查）。</p>
     */
    private final Long sideSourceSessionId;

    /**
     * 绑定的协作团队；{@code null}=非团队会话。
     *
     * <p>可变：随执行绑定一起改写（见 {@link #changeExecutionBinding}）。与 workspaceId 不同 ——
     * 工作空间的绑定是创建时一次性确定的（后置改写会把会话引到另一个宿主机目录），
     * 而团队只影响编排身份，不含宿主机路径，因此允许会话中途换绑。</p>
     */
    private Long teamId;

    /**
     * 单 Agent 执行体；只有本次改造之前落库的存量行会是 {@code null}，读侧按内置默认智能体解析。
     *
     * <p>写侧不再产生空值：新建、换绑与定时任务会话都由 {@code SessionServiceImpl} 归一成
     * 具体的 Agent id（未指定即默认智能体）。与 {@link #agentId} 是两列两义：那一列是
     * 「子会话属于谁」的反查键，本列是「本会话用谁执行」。团队会话下本列惰性：指挥者优先
     * （见 {@code RequestPreparer}）。</p>
     */
    private Long executorAgentId;

    /**
     * 会话当前发送意图（下一轮的默认模式）：{@code AUTO / PLAN / ASK}，默认 {@code AUTO}。
     *
     * <p>随每轮受理同步写入；已发出的一轮按轮次快照（{@code chat_turn.submit_mode}）固化，
     * 所以它只决定「下一轮默认带什么意图」，**不参与执行锁**。</p>
     */
    @Builder.Default
    private SubmitMode submitMode = SubmitMode.AUTO;

    /** 会话创建来源；默认 USER，定时任务每次触发新建为 SCHEDULED。 */
    @Builder.Default
    private final SessionSource source = SessionSource.USER;

    /** 所属定时任务 ID（仅 {@code source == SCHEDULED} 时非空，用于审计反查）。 */
    private final Long scheduledTaskId;

    private final Instant createTime;
    /** 行最近一次写入的时间（技术时间戳），不参与排序。 */
    private Instant updateTime ;
    /**
     * 最后活动时间：真实会话活动（消息落库）的时刻，侧栏排序与「多久没动过」标签的口径。
     *
     * <p>领域侧只读：推进它的是消息落库那条单语句，本聚合不提供任何变更入口 ——
     * 改名、置顶、已读、上下文用量回写都不是会话活动，一旦它们能改这一位，
     * 侧栏就会因为「被点开过」而重新排序。</p>
     */
    private Instant lastActivityTime;

    /**
     * 上下文用量快照：最近一次终结执行上报的模型上下文占用。
     *
     * <p>由框架 loop 结束填充的 {@code Execution.contextUsageMetric} 在执行终结后同步落库
     * （{@code SessionAggregateService}），随 {@code /session/tree} 接口下发供前端
     * 「上下文用量」指示器在**无任何 loop 运行**（历史加载、刷新页面）时也能展示——
     * 实时口径仍以 {@code CONTEXT_UPDATE} 事件为准，本快照只兜住「没有事件可发」的空窗。</p>
     */
    private Long contextTokenCount;
    /** 上报时的上下文上限 token（框架运行时 max-tokens）；null=尚未采集。 */
    private Integer contextMaxTokens;
    /** {@code contextTokenCount / contextMaxTokens}，可能大于 1（超限）；null=尚未采集。 */
    private Double contextRatio;

    /** 消息视图（仅内存装配，不落库）；{@code @Builder.Default} 避免 null。 */
    @Builder.Default
    private List<SessionMessage> messages = List.of();

    public boolean isSubSession() {
        return rootSessionId != null && rootSessionId != ROOT_SESSION_ID;
    }

    public boolean isScheduled() {
        return source == SessionSource.SCHEDULED;
    }

    /**
     * 回写上下文用量快照。与 {@link #changeExecutionBinding} 不同构：这是统计型旁路数据，
     * **不推进 {@code lastActivityTime}**——会话列表按活动时间排序，用量回写不该把会话顶到最前。
     * {@code tokenCount} 为 null（执行异常未采集到）时整体跳过，保留上一次已知值。
     */
    public void changeContextUsage(Long tokenCount, Integer maxTokens, Double ratio) {
        if (tokenCount == null || tokenCount < 0) return;
        this.contextTokenCount = tokenCount;
        this.contextMaxTokens = maxTokens;
        this.contextRatio = ratio;
    }

    /**
     * 用户显式改名：名字从此不再由系统自动生成，首条消息也不许覆盖。
     *
     * <p>{@link #rename} 与 {@link #markAutoName} 是这条状态机仅有的两个入口，
     * 别在应用层直接改 {@code nameAuto}。</p>
     */
    public void rename(@NonNull String name) {
        if (name.isEmpty()) return;
        this.name = SessionNameRules.fitName(name);
        clearAutoName();
        update();
    }

    /** 名字回到「系统自动生成」状态（首条消息据此决定是否改名）。 */
    public void markAutoName() {
        this.nameAuto = true;
    }

    /** 名字归用户所有：此后自动改名一律跳过。 */
    public void clearAutoName() {
        this.nameAuto = false;
    }

    /**
     * 清掉草稿标记，会话转为正式会话。
     *
     * <p>只改内存状态；落库必须走仓储的单语句 {@code promoteDraft}（连同改名一起，
     * 且版本自增），不要用 {@code updateById} 整行回写。</p>
     */
    public void clearDraftKey() {
        this.draftKey = null;
    }

    /**
     * 整笔覆盖执行绑定：团队 / 单 Agent 两者一次写入，{@code null} 表示清空该维。
     *
     * <p><b>唯一写入口</b>：两个字段都进执行快照，所以「本轮执行未结束时不许改」的闸门由应用层
     * 在调用本方法之前问过（{@code SessionExecutionGuard#requireNoUnfinishedExecution}）；
     * 领域模型不感知执行状态。变更后统一刷新 {@code updateTime}（与 rename 同构）。</p>
     *
     * <p>审批档位不在本方法里：它是全局设置，改它不针对某个会话（见 {@code user_configs.permissionMode}）。</p>
     */
    public void changeExecutionBinding(SessionExecutionBinding binding) {
        if (binding == null) {
            throw new ClientException("执行绑定不能为空");
        }
        this.teamId = binding.teamId();
        this.executorAgentId = binding.executorAgentId();
        update();
    }

    /**
     * 换发送意图（下一轮默认模式）：<b>不上锁</b>。
     *
     * <p>与 {@link #changeExecutionBinding} 的锁定语义相反：它只决定下一轮带什么意图，
     * 本轮按轮次快照固化，所以运行中切换意图不会让「跑到一半的执行」变成另一套口径；
     * 也因此它单独成方法，不塞进执行绑定里去开豁免分支。</p>
     */
    public void changeSubmitMode(SubmitMode submitMode) {
        this.submitMode = submitMode == null ? SubmitMode.AUTO : submitMode;
        update();
    }

    /** 变更会话级权限档位覆写；{@code null} 表示恢复继承全局默认。 */
    public void changePermissionMode(AgentPermissionMode permissionMode) {
        this.permissionMode = permissionMode;
        update();
    }

    /** 变更会话级模型覆写；{@code null} 表示恢复继承默认模型解析。 */
    public void changeModelId(Long modelId) {
        this.modelId = modelId;
        update();
    }

    /**
     * 绑定会话归属的 Agent（子代理会话落库时写入）。
     *
     * <p>与 {@link #changeExecutionBinding} 同构：变更非 final 字段后刷新 {@code updateTime}。
     * 不在此处限制「只能子会话绑定」——那是应用层编排事实，领域模型不感知会话派生关系。</p>
     */
    public void changeAgent(Long agentId) {
        this.agentId = agentId;
        update();
    }

    private void update() {
        this.updateTime = Instant.now();
    }

}
