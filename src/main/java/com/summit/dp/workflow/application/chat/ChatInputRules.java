package com.summit.dp.workflow.application.chat;

import com.summit.dp.shared.exception.ClientException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 输入正文长度上限的唯一校验入口。
 *
 * <p>上限来自 {@code lingxi.chat.input-max-chars}：界面 maxlength、草稿存储与后端校验共用同一个键，
 * 任何一处另写死数字都会导致「说得过去却被拒」或「界面允许却存不进库」。</p>
 *
 * <p>按 codePoint 计：{@code String#length()} 把 emoji 算两个字符，与用户看到的字数不一致。</p>
 */
@Component
public class ChatInputRules {

    /** 配置缺省值，与 application.yaml 的默认值保持一致。 */
    private static final int DEFAULT_MAX_CHARS = 200_000;

    private final int maxChars;

    public ChatInputRules(@Value("${lingxi.chat.input-max-chars:200000}") int maxChars) {
        // 配错成 0 或负数时按缺省处理，否则任何输入都会被拒，等于把功能关死。
        this.maxChars = maxChars > 0 ? maxChars : DEFAULT_MAX_CHARS;
    }

    /** 超限直接拒绝；null 与空串各有归属的判空，这里不重复拦。 */
    public void check(String input) {
        if (input == null) {
            return;
        }
        throwIf(input.codePointCount(0, input.length()) > maxChars,
                "输入内容不能超过 " + maxChars + " 个字符");
    }

    /** 上限值本身：下发给界面做 maxlength，保证前后端口径同源。 */
    public int maxChars() {
        return maxChars;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
