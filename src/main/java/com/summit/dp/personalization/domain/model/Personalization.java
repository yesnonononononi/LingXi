package com.summit.dp.personalization.domain.model;

import com.summit.dp.shared.exception.ClientException;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.Map;

/**
 * Personalization 领域模型（生成骨架）
 * <p>业务字段与领域方法按需在生成后补充，
 * 建议创建/状态变更收敛为静态工厂与领域方法。</p>
 */
@Data
@Builder
public class Personalization {
    /** 回复风格正文最大长度。 */
    public static final int REPLY_STYLE_MAX_LENGTH = 2_000;

    private final Long id;
    /** 回复风格正文（自由文本）；空串表示不设定特定风格。 */
    private String replyStyle;
    // agent对用户的称呼
    private String title;
    // agent的通用名字
    private String commonAgentName;
    private String customInstruction;
    // 动作名 -> 组合键文本；动作名单由前端持有，此处只做存储与去重校验
    private Map<String, String> shortcuts;
    @Builder.Default
    private final Instant createAt = Instant.now();
    private Instant updateAt;


    public void changeTitle(String title) {
        throwIf(title == null, "称呼不能为 null，清除称呼请传空字符串");
        this.title = title;
        this.updateAt = Instant.now();
    }

    public void changeCommonAgentName(String commonAgentName) {
        throwIf(commonAgentName == null, "助手名字不能为 null，清除名字请传空字符串");
        this.commonAgentName = commonAgentName;
        this.updateAt = Instant.now();
    }

    public void changeCustomInstruction(String customInstruction) {
        throwIf(customInstruction == null, "自定义指令不能为 null，清除指令请传空字符串");
        this.customInstruction = customInstruction;
        this.updateAt = Instant.now();
    }

    public void changeShortcuts(Map<String, String> shortcuts) {
        this.shortcuts = ShortcutBindings.of(shortcuts);
        this.updateAt = Instant.now();
    }

    public void changeReplyStyle(String replyStyle) {
        throwIf(replyStyle == null, "回复风格不能为 null，清除风格请传空字符串");
        throwIf(replyStyle.trim().length() > REPLY_STYLE_MAX_LENGTH,
                "回复风格长度不能超过" + REPLY_STYLE_MAX_LENGTH);
        this.replyStyle = replyStyle;
        this.updateAt = Instant.now();
    }

    public void throwIf(boolean condition, String message){
        if (condition) {
            throw new ClientException(message);
        }
    }

}
