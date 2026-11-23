package com.summit.dp.workflow.application.chat;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.Builder;
import lombok.Data;
import java.util.Set;

/** 已落库请求返回轮次 ID，待发送请求返回队列 ID。 */
@Data
@Builder
public class ChatAcceptanceVO {

    /** 本次轮次所属会话 ID（新建会话时即其权威雪花 ID）。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long sessionId;

    /** 本次受理创建的业务轮次 ID；与落库轮次一致，是前端对齐事件与历史的键。 */
    @JsonSerialize(using = ToStringSerializer.class)
    private Long turnId;

    private String pendingId;

    /**
     * 本轮已被用户停止：服务端什么都没落库。
     *
     * <p>只在「解析过程中用户点了停止」这种窗口里出现。前端据此撤掉乐观消息、不报发送失败 ——
     * 报失败会诱导用户重发一条他刚刚主动放弃的内容。</p>
     */
    private boolean stopped;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long historyRevision;
    /** 重发只按服务端确认的范围清理界面，避免旧轮次被历史合并重新带回。 */
    private Set<String> invalidatedTurnIds;
    private Set<String> invalidatedExecutionIds;
}
