package com.summit.dp.shared.vo;


import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;

import java.time.Instant;

/** 列表、详情与会话树共用的会话视图。 */
@Data
@Builder
public class SessionVO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private Long version;
    private Long historyRevision;

    private String name;
    @JsonProperty("isRead")
    @Getter(onMethod_ = @JsonProperty("isRead"))
    private boolean isRead;
    /**
     * 是否置顶（侧栏排序最前一级）。
     *
     * <p><b>子会话返回所属根会话的值</b>：子会话自身不可置顶，它在二级树里跟随父会话，
     * 若这里回传自己的 FALSE，父会话置顶而子会话显示未置顶就是自相矛盾的视图。</p>
     *
     * <p>同样必须显式 {@code @JsonProperty("isPinned")}：Jackson 对 {@code isXxx} 布尔字段
     * 默认产出 {@code pinned}，与前端类型里的 {@code isPinned} 对不上，表现为「刷新后置顶全丢」。</p>
     */
    @JsonProperty("isPinned")
    @Getter(onMethod_ = @JsonProperty("isPinned"))
    private boolean isPinned;
    /**
     * 是否为草稿会话（点「新会话」建出来、还没发过首条消息的暂存位）。
     *
     * <p>唯一判据是 {@code session.draft_key} 非空，首个用户消息受理时被置 NULL。
     * 前端据此把它从会话树里藏起来——列表接口本身也已过滤，这里保留标识的原因有两点：
     * 建会话接口返回的正是这条草稿（前端要能识别），以及本地列表在转正前就持有它。</p>
     */
    @JsonProperty("isDraft")
    @Getter(onMethod_ = @JsonProperty("isDraft"))
    private boolean isDraft;
    /** 侧栏四态；新会话与取消执行没有结果标记。 */
    private String renderStatus;
    /**
     * 展示状态组合（后端唯一来源，前端不再猜测）：进行中状态，取值 IDLE | RUNNING | SUSPENDED。
     * 无进行中执行时为 IDLE（缺省输出 IDLE，前端免判空）。
     */
    private String runStatus;
    /**
     * 展示状态组合：最近一次已终结执行的结果，取值 COMPLETED | FAILED | CANCELLED；从未终结为 null。
     * 与 {@link #runStatus} 相互独立、可同时非空。
     */
    private String lastOutcome;
    /**
     * 会话绑定的 Agent；{@code null} 表示未绑定 Agent 的普通会话 / 根会话。
     * <p>子代理会话返回其自身的子 Agent（{@code session.agent_id}），不再回落全局单例身份。</p>
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long agentId;
    /** 会话绑定的 Agent 名称（冗余字段供视图展示） */
    private String agentName;
    /** 外部标准 ACP Agent 委派节点标识；非外部 ACP 子会话为 null。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String externalPeerKey;
    /** 所属根会话 ID；0 表示自身就是根会话（团队模式下的委派发起会话） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long rootSessionId;
    /**
     * 分叉来源会话 id；{@code null} 表示不是分叉出来的会话。
     *
     * <p>侧栏的分叉标识只认这一位：会话名里的「（分叉）」是文案，改名就没了。</p>
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long branchSourceSessionId;
    /**
     * 侧栏聊天依附的来源会话 id；{@code null} 表示不是侧栏会话。
     *
     * <p>侧栏会话不进主列表，只能从来源会话的入口找回 —— 这个字段就是那条链路的钥匙。</p>
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long sideSourceSessionId;
    /** 会话创建时间；子会话用它与父消息流按时间归并 */
    private Instant createTime;
    /** 会话最近一次行写入的时间（技术时间戳），不是排序口径。 */
    private Instant updateTime;
    /**
     * 会话最后活动时间：真实会话活动（消息落库）的时刻。
     *
     * <p>侧栏排序与「多久没动过」标签的唯一口径。已读、置顶、改名、上下文用量回写都不推进它，
     * 所以点开一条旧会话不会把它重新顶到前面。新会话无消息时的取值就是创建时间。</p>
     */
    private Instant lastActivityTime;
    /** 绑定的规范化工作目录绝对路径（可空） */
    private String cwd;
    /** 会话级权限档位覆写（可空，空表示继承全局默认） */
    private String permissionMode;
    /** 会话级模型配置覆写（可空，空表示继承默认解析） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long modelId;
    /** 会话绑定的协作团队 id（可经 PUT /session/{id}/execution-binding 换绑；null=非团队会话） */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long teamId;
    /**
     * 单 Agent 执行体 id；{@code null} 表示本会话不是单 Agent 会话（按「无 Agent」运行）。
     *
     * <p>与 {@link #agentId} 不是同一回事：那一列是子代理会话的归属关系，本列是本会话的执行身份。</p>
     */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long executorAgentId;
    /** 单 Agent 执行体的名称（冗余字段供视图展示）；无执行体时为空。 */
    private String executorAgentName;
    /** 会话当前发送意图：{@code AUTO} / {@code PLAN} / {@code ASK}（前端模式徽标与斜杠命令读它）。 */
    private String submitMode;
    /** 会话来源：USER（普通交互会话）/ SCHEDULED（定时任务审计会话）/ SIDE（侧栏聊天会话）。 */
    private String source;
    /** 所属定时任务 id（仅 SCHEDULED 会话非空）。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long scheduledTaskId;
    /** 树查询批量统计的消息条数；未查询时不输出该字段。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long messageCount;

    /**
     * 上下文用量快照（三项同源，来自最近一次终结执行回写的 session 表快照）：
     * 已用 token / 上限 token / 比率（可能大于 1）。任一项为 null 表示尚未采集——
     * 前端「上下文用量」指示器在无 {@code CONTEXT_UPDATE} 事件（历史加载）时以此渲染。
     *
     * <p><b>与 {@link #contextMaxTokens} 同为 {@code Integer}</b>：本工程的 Jackson 全局把
     * {@code Long} 序列化成字符串（ID 必须字符串），token 计数若用 {@code Long} 会变成
     * {@code "148200"}，与相邻的 {@code 200000}（数值）类型不一致，前端按 number 解析即失效。
     * token 计数永远到不了 int 上限，因此一律 {@code Integer}；只有 ID 才是 {@code Long}。</p>
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer contextTokenCount;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer contextMaxTokens;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Double contextRatio;
}
