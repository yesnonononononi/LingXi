package com.summit.lx.session.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/** 会话元数据持久化对象。消息与工作空间分别通过 id 关联独立表。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("session")
public class SessionPO {

    /** 根会话自身的 {@code root_session_id} 取值（无派生来源）。 */
    public static final long ROOT_SESSION_ID = 0L;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long version;
    private Long historyRevision;


    private Long rootSessionId;
    /** 会话归属的 Agent；根会话为 NULL，子代理会话为其子 Agent（本地与外部 ACP 统一使用）。 */
    private Long agentId;
    /** 同根会话下同 Agent 的第几路子会话编号；创建时确定，不允许旁路 updateById 覆写。 */
    @TableField(value = "seq", updateStrategy = FieldStrategy.NEVER)
    private Integer seq;
    private String name;
    /**
     * 名字是否仍由系统自动生成（用户手动改名即置 false，此后首条消息不再覆盖）。
     *
     * <p>必须独立成列：判「要不要拿首条提问改名」的时候，靠名字内容去猜（比如等于「新会话」）
     * 会把用户自己起的同名会话也一起覆盖。</p>
     */
    private Boolean nameAuto;
    /**
     * 草稿会话的去重键：{@code 'cwd:<hash>'} 或 {@code 'cwd:none'}（由工作目录算出）；非草稿为 NULL。
     *
     * <p><b>必须 ALWAYS</b>：首条消息落库要把 draft_key 置回 NULL，而 MyBatis-Plus 的
     * {@code updateById} 默认跳过 null 字段 —— 不加这条，草稿标记永远清不掉，
     * 表现为「同一个工作空间再点新会话，永远拿回上一次那个已经聊过的会话」。
     * 与上面 {@code teamId} 是同一个坑。</p>
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String draftKey;
    @TableField(value = "is_read", updateStrategy = FieldStrategy.NEVER)
    private Boolean isRead;
    /**
     * 置顶：用户显式意图，只影响列表排序。
     *
     * <p><b>必须 NEVER</b>：置顶与已读同性质，只由 {@code updatePinned} 单语句写入。
     * 若让聚合的 {@code updateById} 带上它，旁路写（如执行终结回写上下文用量）会拿着读出来的旧快照
     * 把刚 pin 好的行覆盖回 FALSE —— 表现为「pin 了，跑完一轮又自己掉了」。</p>
     */
    @TableField(value = "is_pinned", updateStrategy = FieldStrategy.NEVER)
    private Boolean isPinned;
    /** 规范化后的宿主机工作目录绝对路径；NULL 表示未绑定工作目录。 */
    private String cwd;
    /**
     * 逻辑归属的项目目录绝对路径；普通会话默认同 {@code cwd}，工作树会话指向发起时的项目目录。
     *
     * <p><b>必须 NEVER</b>：归属目录只在创建时确定，不允许旁路 {@code updateById} 覆写。</p>
     */
    @TableField(value = "project_dir", updateStrategy = FieldStrategy.NEVER)
    private String projectDir;
    /** 会话级模型覆写；NULL 表示继承默认解析。 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long modelId;
    /**
     * 分叉来源会话 id；NULL=不是分叉出来的会话。
     *
     * <p><b>必须 NEVER</b>：只在分叉落库那一刻写入，之后任何整行回写（改名、上下文用量）都不该动它。</p>
     */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long branchSourceSessionId;
    /**
     * 侧栏聊天依附的来源会话 id；NULL=不是侧栏会话。
     *
     * <p><b>必须 NEVER</b>：只在建侧栏那一刻写入，之后任何整行回写（改名、上下文用量）都不该动它。
     * 与 {@code branchSourceSessionId} 分开两列：分叉是平等副本（删原会话不删它），
     * 侧栏是依附关系（删来源会话必须连带删），生命周期不同。</p>
     */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long sideSourceSessionId;
    /**
     * 绑定的协作团队；NULL=非团队会话。
     *
     * <p><b>必须 ALWAYS</b>：解绑（把 team_id 写回 NULL）是合法操作，而 MyBatis-Plus 的
     * {@code updateById} 默认跳过 null 字段 —— 不加这条，解绑会静默失效：领域模型已改成 null，
     * 库里仍是旧值，表现为「下拉框清空了团队但后端还在按团队编排」。</p>
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long teamId;
    /**
     * 单 Agent 执行体；NULL=本会话不是单 Agent 会话。
     *
     * <p><b>必须 ALWAYS</b>（与 {@code teamId} 同一个坑）：把会话从「单 Agent」改成「无 Agent」
     * 要真的往库里写 NULL，否则界面上选的那层身份早没了、后端还在按它编排。</p>
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long executorAgentId;
    /** 会话来源（USER / SCHEDULED）：创建时确定，不允许旁路 updateById 覆写。 */
    @TableField(value = "source", updateStrategy = FieldStrategy.NEVER)
    private String source;

    /** 关联定时任务 ID：创建时确定，不允许旁路 updateById 覆写。 */
    @TableField(value = "scheduled_task_id", updateStrategy = FieldStrategy.NEVER)
    private Long scheduledTaskId;
    /**
     * 上下文已用 token：最近一次终结执行由框架 loop 结束填充的 {@code Execution.contextUsageMetric}
     * 上报（见 SessionAggregateService）；NULL=尚未采集（新会话 / 旧数据）。
     */
    private Long contextTokenCount;
    /** 上报时的上下文上限 token（框架运行时 max-tokens）；NULL=尚未采集。 */
    private Integer contextMaxTokens;
    /** {@code context_token_count / context_max_tokens}，可能大于 1（超限）；NULL=尚未采集。 */
    private BigDecimal contextRatio;
    private Instant createTime;
    /** 行最近一次写入的时间（技术时间戳：已读/置顶/改名/用量回写都会刷新），不参与排序。 */
    private Instant updateTime;
    /**
     * 最后活动时间：真实会话活动（消息落库）的时刻，侧栏排序与「多久没动过」标签的唯一口径。
     *
     * <p><b>必须 NEVER</b>：整行 {@code updateById}（改名、上下文用量回写）拿着读出来的旧快照，
     * 会把刚被消息推进的值写回旧值 —— 表现为「刚聊完的会话又沉回老位置」。
     * 它唯一的写入口是消息落库那条单语句（见 {@code SessionMessageRepositoryImpl#appendAll}）。</p>
     *
     * <p>列上没有 {@code ON UPDATE}：同表 {@code update_time} 一被任何旁路写刷新，
     * 跟着刷的这列立刻就被置顶、已读污染回原样。</p>
     */
    @TableField(value = "last_activity_time", updateStrategy = FieldStrategy.NEVER)
    private Instant lastActivityTime;


}
