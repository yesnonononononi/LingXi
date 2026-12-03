package com.summit.dp.workflow.infrastructure.stream;

import com.summit.core.conversation.event.Event;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 事件扇出枢纽：把一条事件投给**全部**已启用的传输通道。
 *
 * <p><b>为什么需要它</b>：{@code AgentEventTransport} 抽出后，若调用方仍直接注入某一个通道，
 * 新增通道就得回头改遍所有推送点 —— 那只是把耦合从实现类挪到了调用点。
 * 业务侧只依赖本枢纽这一个入口，新增通道（WS / 未来其它）自动受益。</p>
 *
 * <p><b>为什么用 {@link ObjectProvider} 而不是 {@code List} 直接注入</b>：
 * 本类自身也是 {@link AgentEventTransport} 的 bean，构造期直接注入 {@code List} 会要求
 * 「构造自己所需列表时自己已存在」而形成循环依赖。{@code ObjectProvider} 延迟到调用时解析，
 * 既避开循环，也自动纳入后续新增的通道 bean。</p>
 *
 * <p><b>单通道失败不阻断其它通道</b>：各通道自身已实现「写失败摘流」，
 * 这里再兜一层防御异常外溢 —— 某个通道的序列化或发送 bug 不能让整条推送链断掉，
 * 否则 SSE 坏了会连带 WS 一起收不到。</p>
 */
@Slf4j
@Component
@Primary
public class EventTransportHub implements AgentEventPublisher {

    private final ObjectProvider<AgentEventTransport> channels;

    public EventTransportHub(ObjectProvider<AgentEventTransport> channels) {
        this.channels = channels;
    }

    @Override
    public void publish(long rootSessionId, Event event) {
        for (AgentEventTransport channel : activeChannels()) {
            try {
                channel.publish(rootSessionId, event);
            } catch (RuntimeException e) {
                log.warn("通道推送框架事件失败，跳过该通道: channel={}, event={}, error={}",
                        channel.getClass().getSimpleName(), event.type(), e.getMessage());
            }
        }
    }

    @Override
    public void publishBusiness(long rootSessionId, String eventName, Object payload) {
        for (AgentEventTransport channel : activeChannels()) {
            try {
                channel.publishBusiness(rootSessionId, eventName, payload);
            } catch (RuntimeException e) {
                log.warn("通道推送业务事件失败，跳过该通道: channel={}, event={}, error={}",
                        channel.getClass().getSimpleName(), eventName, e.getMessage());
            }
        }
    }

    /** 全部通道的活跃连接总数，供可观测性使用。 */
    public int connectedCount() {
        return activeChannels().stream().mapToInt(AgentEventTransport::connectedCount).sum();
    }

    /** 全部通道，排除自身（本类不是传输通道）。 */
    private List<AgentEventTransport> activeChannels() {
        return channels.stream()
                .filter(channel -> channel != this)
                .toList();
    }
}
