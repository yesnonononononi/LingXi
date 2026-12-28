package com.summit.lx.turn.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.summit.lx.shared.persistence.handler.LargeTextTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.ibatis.type.JdbcType;

import java.time.Instant;

/**
 * chat_turn 表映射。
 *
 * <p>业务轮次是「用户单次请求」的权威记录，独立于框架 {@code execution}（后者是运行时快照）。
 * {@code execution_id} 可空：受理时框架执行可能还不存在；启动前就失败时永远为空。</p>
 *
 * <p>token 用量列 {@code null} = 未采集到，{@code 0} = 确实为 0 —— 两者必须可区分，
 * 配合 MyBatis-Plus 默认的 NOT_NULL 更新策略，未赋值的列不会进入 UPDATE，
 * 因此「写 null」等价于「不改动已知值」。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("chat_turn")
public class ChatTurnPO {

    @TableId(type = IdType.INPUT)
    private Long id;
    private Long version;


    @TableField("session_id")
    private Long sessionId;

    /** 发起本次子 Agent 委派的主轮次；普通用户提问为空。 */
    @TableField("parent_turn_id")
    private Long parentTurnId;

    /** 关联的框架执行 ID；可为空。 */
    @TableField("execution_id")
    private Long executionId;

    /** ACCEPTED / RUNNING / WAITING / COMPLETED / FAILED / CANCELLED。 */
    @TableField("status")
    private String status;

    @TableField("model_name")
    private String modelName;

    @TableField("model_provider")
    private String modelProvider;

    /** 本轮思考强度档位快照；null = 该轮早于本字段落库。 */
    @TableField("reasoning_effort")
    private String reasoningEffort;

    /** 本轮受理时生效的会话目标 ID；null = 本轮没有目标。 */
    @TableField("goal_id")
    private Long goalId;

    @TableField("input_token_count")
    private Long inputTokenCount;

    @TableField("output_token_count")
    private Long outputTokenCount;

    @TableField("total_token_count")
    private Long totalTokenCount;

    @TableField("cache_tokens")
    private Long cacheTokens;

    @TableField("reasoning_tokens")
    private Long reasoningTokens;

    /** 模型调用累计墙钟（毫秒），跨 loop round 求和；null = 未知。 */
    @TableField("model_ms")
    private Long modelMillis;

    /** 首个 loop round 的首 token 延迟（毫秒）；null = 非流式/未采集，聚合时跳过。 */
    @TableField("ttft_ms")
    private Long firstTokenMillis;

    /** 纯生成时长累计（毫秒，每轮 output − 该轮 TTFT）；null = 未知。 */
    @TableField("generation_ms")
    private Long generationMillis;

    /** 参与计时的 loop round 数；null = 未知。 */
    @TableField("model_round_count")
    private Integer modelRoundCount;

    @TableField("started_at")
    private Instant startedAt;

    @TableField("completed_at")
    private Instant completedAt;

    /** 面向用户的失败原因；仅 status=FAILED 时渲染。 */
    @TableField(value = "error_reason", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String errorReason;

    /** 面向用户的轮次提示（保留输入、外部代理会话重建等）；成功轮次也渲染。 */
    @TableField(value = "notice", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String notice;

    /** 本轮正文锚定的模型响应身份；NULL = 未锚定（按「数值最大的响应」推断）。 */
    @TableField("body_anchor_response_id")
    private String bodyAnchorResponseId;

    /** 命令受理身份：发送/重发入口的 commandId；同 ID 重试据此幂等。 */
    @TableField("command_id")
    private String commandId;

    /** 命令请求摘要；同 commandId 但内容不同即拒绝重放。 */
    @TableField("command_digest")
    private String commandDigest;

    /** 分叉来源轮次；NULL = 用户真实轮次，非 NULL = 由该轮复制而来（用量对账据此跳过复制行）。 */
    @TableField("branch_source_turn_id")
    private Long branchSourceTurnId;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;
}
