package com.summit.lx.email.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;

/**
 * Email 持久化对象，映射 {@code email} 表。
 * <p>主键为应用层生成的雪花 id（{@link IdType#INPUT}），不依赖数据库自增。
 * 业务键 {@code (workflow_execution_id, recipient_session_id)} 上有唯一索引
 * {@code uk_email_workflow_session}，并发首次建箱由数据库裁决；
 * {@code recipient_agent_id} 只是收件角色快照，不参与建箱判据。</p>
 */
@Data
@TableName("email")
@Builder
public class EmailPO {
    @TableId(type = IdType.INPUT)
    private Long id;
    private Long workflowExecutionId;
    private Long recipientSessionId;
    private Long recipientAgentId;
    private Long teamId;
    private Integer status;
    private Instant createAt;
    private Instant updateAt;
}
