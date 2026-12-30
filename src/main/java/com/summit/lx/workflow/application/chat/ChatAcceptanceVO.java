package com.summit.lx.workflow.application.chat;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.MessageAttachmentVO;
import lombok.Builder;
import lombok.Data;
import java.util.List;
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
     * 本轮已落库提问的附件（含由草稿图片转成的图片附件）。
     *
     * <p>草稿图片的字节在受理落库时被清掉，界面上那串草稿地址随即失效；回执带回权威附件，
     * 前端才能在受理当帧换成会话附件地址，而不是等轮次视图回填。列表与落库的用户消息是同一份，
     * 逐条与之后视图下发的 {@code userAttachments} 一致。</p>
     */
    private List<MessageAttachmentVO> userAttachments;

    /**
     * 本轮已被归档的结构化输入 Schema（图片引用已是会话附件标识，带读取 URL）。
     *
     * <p>受理时调用的草稿目录会整目录清掉，Schema 里指向 {@code draftImageId} 的预览图随即失效；
     * 回执带回归档后的 Schema，前端才能在受理当帧把乐观气泡换成会话附件地址，而不必等下一帧。
     * 与落库的用户消息是同一批，逐条与之后视图下发的 {@code userInputSchemas} 一致。</p>
     */
    @Builder.Default
    private List<ChatInputSchemaVO> userInputSchemas = List.of();

    /**
     * 本轮已被用户停止：服务端什么都没落库。
     *
     * <p>只在「解析过程中用户点了停止」这种窗口里出现。前端据此撤掉乐观消息、不报发送失败 ——
     * 报失败会诱导用户重发一条他刚刚主动放弃的内容。</p>
     */
    private boolean stopped;

    @JsonSerialize(using = ToStringSerializer.class)
    private Long historyRevision;
    /**
     * 受理后会话的权威物理工作目录。
     *
     * <p>首条命令要求在新工作树中启动时，服务端在受理事务里建出工作树并把会话的 {@code cwd}
     * 迁到那里（工作树路径由后端自己的目录规则生成，客户端算不出来）。前端据它把本地会话
     * 改到新目录，否则后续预览与文件操作仍按旧目录走。</p>
     */
    private String cwd;

    /** 重发只按服务端确认的范围清理界面，避免旧轮次被历史合并重新带回。 */
    private Set<String> invalidatedTurnIds;
    private Set<String> invalidatedExecutionIds;
}
