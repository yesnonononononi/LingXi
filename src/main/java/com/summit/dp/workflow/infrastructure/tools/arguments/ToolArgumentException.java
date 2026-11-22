package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.summit.dp.shared.exception.ClientException;

/**
 * 工具参数不可用。
 *
 * <p>消息本身就是回给模型的完整文案（中文、说明可用参数），不是给开发者看的堆栈。
 * 继承 {@link ClientException}：工具层已有的 {@code catch (ClientException)} 分支
 * 自然会把它回成可读回执，不需要每个 Executor 各写一遍。</p>
 */
public class ToolArgumentException extends ClientException {

    public ToolArgumentException(String message) {
        super(message);
    }

    /** 各 Executor 的兜底 catch 会把异常拼进工具回执，类全名对模型只是噪音。 */
    @Override
    public String toString() {
        return getMessage();
    }
}
