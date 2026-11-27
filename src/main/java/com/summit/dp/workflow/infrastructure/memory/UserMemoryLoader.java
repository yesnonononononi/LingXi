package com.summit.dp.workflow.infrastructure.memory;

import com.summit.core.compact.TokenEstimator;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.dp.workflow.application.chat.MemoryLoader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * 把跨项目用户级长期记忆注入请求动态上下文（{@code ContextSpec.memory}）。
 *
 * <p>行为与 {@link AgentsMdLoader} 保持一致：受 {@code maxTokens} 上限按行截断，
 * 提示词末尾不写内容相关的动态数字（字数、估算 token、行数），只写配置派生的上限与目标，
 * 防止改一行记忆就击穿提示词前缀缓存。</p>
 */
@Slf4j
@Component
@Order(15)
@RequiredArgsConstructor
public class UserMemoryLoader implements MemoryLoader {

    private final UserMemoryStore store;
    private final TokenEstimator tokenEstimator;

    @Override
    public List<String> load(WorkspaceSpec workspace) {
        Path path = store.resolvePath();
        if (path == null) {
            return List.of();
        }
        String body = store.read().strip();
        if (body.isEmpty()) {
            return List.of();
        }
        return List.of("### 用户长期记忆（" + path.getFileName() + "）\n" + bounded(body, path));
    }

    /** 按行截断到用户级记忆 token 上限以内，避免无界正文挤占上下文窗口。 */
    private String bounded(String body, Path file) {
        int maxTokens = store.maxTokens();
        if (maxTokens <= 0) {
            return body;
        }
        int total = tokenEstimator.estimateText(body);
        if (total <= maxTokens) {
            return body;
        }
        StringBuilder kept = new StringBuilder();
        int used = 0;
        for (String line : body.lines().toList()) {
            int cost = tokenEstimator.estimateText(line + "\n");
            if (used + cost > maxTokens) {
                break;
            }
            kept.append(line).append('\n');
            used += cost;
        }
        log.debug("用户长期记忆已截断: path={}, totalTokens={}, keptTokens={}", file, total, used);
        return kept + "\n【已截断】用户长期记忆超过 " + maxTokens + " token 上限，此处只保留前面部分。"
                + "请使用 write_user_memory(OVERRIDE) 一次精简合并至 " + store.compactTargetTokens()
                + " token 以内（低水位目标）；文件：" + file.toAbsolutePath() + "。";
    }
}
