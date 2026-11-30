package com.summit.dp.instruction.domain.model;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/** 某一轮对话之后的「下一句指令」预测；同一轮只保留最新一份。 */
@Getter
@Builder
public class Instruction {

    /** 没有上下文投喂的基线口径（V43 之前的存量行）；度量分桶时它就是「旧口径」那桶。 */
    public static final int BASELINE_PROMPT_VERSION = 1;

    private final Long id;
    private final Long sessionId;
    private final Long turnId;
    /** 生成这条预测的模型；换模型重测时同步更新，便于排查旧结果。 */
    private Long modelId;
    private String nextInstruction;
    /** 生成时所用提示词与上下文的版本；度量按它分桶，不同版本不可混算。 */
    private final int promptVersion;
    /** 用户采纳该建议的时刻；为空表示未采纳。 */
    private Instant acceptedAt;
    private final Instant createAt;
    private Instant updateAt;

    /** 同一轮重新预测：覆盖文本与模型，主键与创建时间保持不变。 */
    public void changeNextInstruction(Long modelId, String nextInstruction) {
        this.modelId = modelId;
        this.nextInstruction = nextInstruction;
        this.updateAt = Instant.now();
    }
}
