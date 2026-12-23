package com.summit.lx.workflow.application.decision;

import com.summit.lx.toolcall.domain.model.ToolCall;
import com.summit.lx.toolcall.domain.model.ToolCallAction;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * 入口提交物：一次决策请求里与业务判定无关的原始事实。
 *
 * <p>v1 与 v2 的差别只落在字段上：v1 没有命令身份与版本校验，所以 commandId / expectedVersion 传
 * {@code null}，摘要改带卡片观察到的版本；v2 全部带齐。搬到一个记录里，是为了让装配规则只写一次。</p>
 *
 * <p>v1 没有 commandId 但摘要照样落库：它让同一决策经 v1 与 v2 落库后可以逐字段比对，
 * 也让日后审计看到一致的事实。</p>
 *
 * @param conversationId  会话 id，可为空（不校验归属）
 * @param card            入口已定位的卡片
 * @param commandId       决策命令身份；v1 没有这一层，传 {@code null}
 * @param expectedVersion 客户端看到的版本；{@code null} 表示不校验
 * @param digestVersion   摘要里带的版本：v1 带观察到的版本，v2 带客户端期望版本
 * @param action          动作判别
 * @param text            用户答复原文，可空
 * @param decisionAnswers PLAN 卡片内嵌待拍板项答案（已按 key 排序归一化）
 * @param settledCallback 恢复落定回调；不需要收尾的入口传 {@code null}
 */
public record DecisionSubmission(
        Long conversationId,
        ToolCall card,
        String commandId,
        Long expectedVersion,
        Long digestVersion,
        ToolCallAction action,
        String text,
        Map<String, String> decisionAnswers,
        Runnable settledCallback
) {
    public DecisionSubmission {
        decisionAnswers = normalizeDecisionAnswers(decisionAnswers);
    }

    /**
     * 归一化待拍板项答案：去首尾空白、按 key 排序，丢弃 null key 与空白 value。
     * 保留空白 key 对应非空 value 的条目，交由校验层按未知标识拒收。
     */
    static Map<String, String> normalizeDecisionAnswers(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> normalized = new TreeMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            String rawKey = entry.getKey();
            String rawValue = entry.getValue();
            if (rawKey == null || rawValue == null) {
                continue;
            }
            String value = rawValue.trim();
            if (value.isEmpty()) {
                continue;
            }
            normalized.put(rawKey.trim(), value);
        }
        return normalized.isEmpty() ? Map.of() : Collections.unmodifiableMap(normalized);
    }
}
