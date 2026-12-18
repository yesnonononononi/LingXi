package com.summit.dp.shared.vo.block;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.dp.shared.vo.ChatInputSchemaVO;
import com.summit.dp.shared.vo.MessageAttachmentVO;

import java.util.List;

/**
 * 一轮的展示视图 —— 历史查询与 SSE 共用的**唯一契约形状**。
 *
 * <p><b>归属与路由分开</b>：{@code sessionId} / {@code turnId} 是块内容的**真实归属**
 * （子会话就是子会话自己的 id）；SSE 的 {@code rootSessionId} 只用于**传输路由**，
 * 不进入本 VO —— 把它当归属键会因子会话、以及根会话「哨兵 0」而错位。</p>
 *
 * <p><b>只有一个对外版本号 {@code viewVersion}</b>：语义是「该 turn 展示的更新批次号」，
 * 每次后端重建/更新该轮视图就递增。历史查询与 SSE 共用它；前端拿到更小的批次号应丢弃
 * （乱序到达的旧帧）。⚠️ 后端重建视图时**建立新基线并作废旧请求**，
 * 因此**不能拿重建前后的编号直接比较**。</p>
 *
 * <p>{@code chat_turn.version} 是数据库乐观锁，属**内部**实现，**不对外** ——
 * 它随每次落库自增，与「展示更新批次」不是同一件事。</p>
 */
public record TurnViewVO(
        @JsonProperty("sessionId") Long sessionId,
        @JsonProperty("turnId") Long turnId,
        @JsonProperty("status") String status,
        @JsonProperty("viewVersion") long viewVersion,
        @JsonProperty("userMessage") String userMessage,
        @JsonProperty("userImageUrls") List<String> userImageUrls,
        @JsonProperty("blocks") List<Block> blocks,
        @JsonProperty("metric") ContextUsageMetric metric,
        @JsonProperty("userMessageId") Long userMessageId,
        @JsonProperty("resumeSupplements") List<ResumeSupplementVO> resumeSupplements,
        // 委派身份随正文下发，避免展示依赖稍后到达的轮次摘要。
        @JsonProperty("parentTurnId") Long parentTurnId,
        // 「本轮改动」清单：随视图同帧下发，卡片不再自己请求汇总（详见 TurnFileChangeVO）。
        @JsonProperty("fileChanges") List<TurnFileChangeVO> fileChanges,
        // 发送意图快照：历史与实时同源，前端据此在气泡上标出「这条是计划模式发出的」。
        @JsonProperty("submitMode") String submitMode,
        // 本轮受理时生效的会话目标 ID；null = 本轮没有目标。
        @JsonProperty("goalId") Long goalId,
        // 用户提问附带的会话文件元数据；与 userImageUrls 对称，不把模型指令塞进 userMessage。
        @JsonProperty("userAttachments") List<MessageAttachmentVO> userAttachments,
        // 用户提问的结构化输入 Schema（代码行评论 / 图片截取评论）；无 Schema 的消息（含旧数据）为空列表。
        @JsonProperty("userInputSchemas") List<ChatInputSchemaVO> userInputSchemas
) {
    public TurnViewVO(Long sessionId, Long turnId, String status, long viewVersion, String userMessage,
                      List<String> userImageUrls, List<Block> blocks, ContextUsageMetric metric, Long userMessageId,
                      List<ResumeSupplementVO> resumeSupplements, Long parentTurnId,
                      List<TurnFileChangeVO> fileChanges, String submitMode, Long goalId) {
        this(sessionId, turnId, status, viewVersion, userMessage, userImageUrls, blocks, metric, userMessageId,
                resumeSupplements, parentTurnId, fileChanges, submitMode, goalId, List.of(), List.of());
    }

    public TurnViewVO(Long sessionId, Long turnId, String status, long viewVersion, String userMessage,
                      List<String> userImageUrls, List<Block> blocks, ContextUsageMetric metric, Long userMessageId,
                      List<ResumeSupplementVO> resumeSupplements) {
        this(sessionId, turnId, status, viewVersion, userMessage, userImageUrls, blocks, metric, userMessageId,
                resumeSupplements, null, List.of(), null, null, List.of(), List.of());
    }

    public TurnViewVO(Long sessionId, Long turnId, String status, long viewVersion, String userMessage,
                      List<String> userImageUrls, List<Block> blocks, ContextUsageMetric metric, Long userMessageId) {
        this(sessionId, turnId, status, viewVersion, userMessage, userImageUrls, blocks, metric, userMessageId,
                List.of(), null, List.of(), null, null, List.of(), List.of());
    }

    public TurnViewVO {
        userImageUrls = userImageUrls == null ? List.of() : List.copyOf(userImageUrls);
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        resumeSupplements = resumeSupplements == null ? List.of() : List.copyOf(resumeSupplements);
        fileChanges = fileChanges == null ? List.of() : List.copyOf(fileChanges);
        userAttachments = userAttachments == null ? List.of() : List.copyOf(userAttachments);
        userInputSchemas = userInputSchemas == null ? List.of() : List.copyOf(userInputSchemas);
    }

    /** 保留整轮元数据、仅替换块列表（供块级增量推送复用）。 */
    public TurnViewVO withBlocks(List<Block> nextBlocks) {
        return new TurnViewVO(sessionId, turnId, status, viewVersion, userMessage, userImageUrls, nextBlocks,
                metric, userMessageId, resumeSupplements, parentTurnId, fileChanges, submitMode, goalId,
                userAttachments, userInputSchemas);
    }
}
