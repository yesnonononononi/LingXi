package com.summit.lx.workflow.application.memory;

import com.summit.core.compact.TokenEstimator;
import com.summit.lx.workflow.infrastructure.memory.UserMemoryStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 用户级长期记忆的只读查询：把「正文取自哪、token 怎么算」收在应用层，供设置页展示。
 *
 * <p>与注入链路同源（{@link com.summit.lx.workflow.infrastructure.memory.UserMemoryLoader} 现读磁盘、
 * 同一个 {@link TokenEstimator} 估算），界面看到的用量口径与超限判定一致。
 * 这里返回<b>磁盘原文</b>：截断只发生在把记忆注入请求时，展示口径不替用户改写文件内容。</p>
 */
@Service
@RequiredArgsConstructor
public class UserMemoryQueryService {

    private final UserMemoryStore store;
    private final TokenEstimator tokenEstimator;

    /** 当前用户级记忆正文与 token 用量；文件不存在或不可读时正文为空串、token 按 0 计。 */
    public UserMemoryVO current() {
        String content = store.read();
        int tokens = content.isEmpty() ? 0 : tokenEstimator.estimateText(content);
        return new UserMemoryVO(content, tokens, store.maxTokens());
    }
}
