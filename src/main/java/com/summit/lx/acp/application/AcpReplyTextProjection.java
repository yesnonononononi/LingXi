package com.summit.lx.acp.application;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 正文 / 思考的 ACP 分片投影：按「会话 + 通道 + 响应标识」记一个已下发字数（水位），
 * 让这类投影完全不依赖上游是否开启了流式分片。
 *
 * <p><b>为什么只记字数</b>：同一个 {@code responseId} 的文字只增不改（框架给每次模型响应一个新标识），
 * 所以「这份文字已经发出去多少字」是唯一需要记住的状态；记住全文既占内存，
 * 又要为「快照与分片谁先到」写两套判断。</p>
 *
 * <p><b>三类来源共用同一份水位</b>：流式分片（增量）、完整文字事件（整段）、
 * 轮次块视图（整段 —— 非流式配置下正文只出现在这里）。谁先到谁下发，
 * 后到的只补水位之后的尾巴，因此不会重复出字；上游没开流式时也能出字。</p>
 *
 * <p><b>水位谁清</b>：会话删除时 {@link #clear(long)} 清掉该会话的全部记录。
 * 响应标识本身每轮唯一，不需要逐轮回收。</p>
 */
@Component
public class AcpReplyTextProjection {

    /** 通道：正文与思考各走一份水位，靠通道区分互不干扰。 */
    public enum Channel {
        TEXT, THINKING
    }

    private final ConcurrentHashMap<Long, ConcurrentHashMap<String, Integer>> emitted = new ConcurrentHashMap<>();

    /**
     * 流式分片：增量原样记账并下发。
     *
     * @return 应下发的内容；空内容返回 {@code null}
     */
    public String takeDelta(long rootSessionId, Channel channel, String responseId, String delta) {
        if (delta == null || delta.isEmpty()) {
            return null;
        }
        if (responseId == null || responseId.isBlank()) {
            // 没有响应标识就无从去重：放行，不猜它属于哪一份文字。
            return delta;
        }
        advance(rootSessionId, key(channel, responseId), delta.length());
        return delta;
    }

    /**
     * 完整文字：只补发水位之后的剩余部分。
     *
     * <p>快照落后于分片（水位已经超出这份全文）时返回 {@code null}：客户端已经看过更多内容，
     * 再发一次就是重复。</p>
     */
    public String takeRemainder(long rootSessionId, Channel channel, String responseId, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (responseId == null || responseId.isBlank()) {
            return text;
        }
        String key = key(channel, responseId);
        int watermark = watermark(rootSessionId, key);
        if (watermark >= text.length()) {
            return null;
        }
        String remainder = text.substring(watermark);
        advance(rootSessionId, key, remainder.length());
        return remainder;
    }

    /** 会话销毁时清掉它的水位，避免长期驻留内存。 */
    public void clear(long rootSessionId) {
        emitted.remove(rootSessionId);
    }

    private String key(Channel channel, String responseId) {
        return channel.name() + ':' + responseId;
    }

    private int watermark(long rootSessionId, String key) {
        ConcurrentHashMap<String, Integer> channels = emitted.get(rootSessionId);
        if (channels == null) {
            return 0;
        }
        Integer current = channels.get(key);
        return current == null ? 0 : current;
    }

    private void advance(long rootSessionId, String key, int length) {
        emitted.computeIfAbsent(rootSessionId, ignored -> new ConcurrentHashMap<>())
                .merge(key, length, Integer::sum);
    }
}
