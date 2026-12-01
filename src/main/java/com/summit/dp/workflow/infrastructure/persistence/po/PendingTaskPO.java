package com.summit.dp.workflow.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.summit.dp.shared.persistence.handler.LargeTextTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.ibatis.type.JdbcType;

import java.time.Instant;

/**
 * 待发送任务行。
 *
 * <p>两段大文本都走 CLOB：正文上限 10 万字符，附件 JSON 会随图片数量增长，
 * 用 VARCHAR 在 H2 上等于重演旧 OOM 事故（见 V1 脚本开头的结论）。</p>
 *
 * <p>列名逐个显式标注：与同层其它 PO 一致，且不依赖全局下划线策略 —— 那类隐式约定
 * 在自建 SqlSessionFactory 的用例里会直接变成 {@code Column "SESSIONID" not found}。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("pending_task")
public class PendingTaskPO {

    /** 雪花 id：主键，也是幂等键的兜底值（不承担排序职责）。 */
    @TableId(type = IdType.INPUT)
    private Long id;

    @TableField("session_id")
    private Long sessionId;

    /**
     * 同会话内的派发顺序：入队取雪花 id（落在队尾），重排后是 0..n-1 的连续序号。
     *
     * <p>{@code updateStrategy = NEVER} 是关键：{@code updateById} 会把整份 PO 回写一遍，
     * 若它也写这一列，用户重排后随便一次「暂停 / 继续 / 失败」落库就会把顺序按 id 还原回去。
     * 顺序只能由 {@code renumber} 的显式 set 改写。</p>
     */
    @TableField(value = "sort_order", updateStrategy = FieldStrategy.NEVER)
    private Long sortOrder;

    @TableField(value = "input_text", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String inputText;

    @TableField(value = "attachments", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String attachments;

    @TableField("model_id")
    private Long modelId;

    @TableField("agent_id")
    private Long agentId;

    @TableField("workspace_id")
    private Long workspaceId;

    /** AUTO / PLAN / ASK：派发时原样作为本轮发送意图。 */
    @TableField("submit_mode")
    private String submitMode;

    /** 这次发送的幂等键：派发时原样用作轮次受理键，历史行可能为空。 */
    @TableField("command_id")
    private String commandId;

    /** PENDING / PAUSED / AWAITING_CONFIRM。 */
    @TableField("status")
    private String status;

    @TableField("failure")
    private String failure;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;
}
