package com.summit.dp.workflow.infrastructure.stream;

import com.summit.core.conversation.event.Event;
import com.summit.dp.remote.application.RemoteCredentialResolver;
import com.summit.dp.workflow.application.port.SessionEventStream;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * SSE 通道实现：把 {@link AgentEventTransport} 的载荷写成 {@code text/event-stream} 帧。
 *
 * <p>连接注册表、分桶投递、写失败摘流、停机收尾全部继承自
 * {@link AbstractEventTransport}；本类只负责「怎么往一个 {@link SseEmitter} 写」这一件事。</p>
 *
 * <p><b>流为什么不需要「执行终结即关流」来兜底</b>（这结论决定了本类的边界）：
 * 摘流有四个触发点，<b>没有一个是业务事件</b> ——
 * {@code connect} 注册的 {@code onCompletion} / {@code onTimeout} / {@code onError}，
 * 以及基类的写失败分支。其中<b>心跳本身就是死连接探测器</b>：
 * 每 {@value #HEARTBEAT_INTERVAL_SECONDS} 秒写一帧，写不出去立刻摘流。所以即便客户端静默消失、
 * 容器三个回调一个都不触发，也会在一个心跳周期内被摘掉，不会无限期滞留。
 * 既然如此，按业务语义去关流（完成 / 失败 / 停止）就只剩副作用：它会在前端下一次发送之前
 * 制造一段没有订阅者的空窗期，因此不这么做。流的存亡交给前端页面的挂载 / 卸载。</p>
 */
@Slf4j
@Component
public class SseEventPublisher extends AbstractEventTransport<SseEmitter> implements SessionEventStream {

    private static final long HEARTBEAT_INTERVAL_SECONDS = 30;

    /**
     * 传输层信号事件名（就绪 / 心跳）。
     *
     * <p>这些是传输层语义，不是框架 {@code AgentEvent}：不进入业务事件通道；
     * 抽成枚举避免字面量散落。</p>
     */
    private enum SignalEvent {
        READY,
        HEARTBEAT
    }

    private final ScheduledExecutorService heartbeatScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "sse-heartbeat");
                t.setDaemon(true);
                return t;
            });

    public SseEventPublisher() {
        heartbeatScheduler.scheduleWithFixedDelay(this::heartbeat,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** 容器关闭初期（早于 WebServer 优雅停机）主动收尾所有活跃连接，释放请求线程与连接。 */
    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        closeAll();
    }

    @PreDestroy
    public void close() {
        closeAll();
        heartbeatScheduler.shutdownNow();
    }

    /**
     * 建立事件流，订阅到指定的根会话。
     *
     * <p>调用方必须先解析出确定的会话身份；入参为 primitive {@code long}，
     * 身份缺失在编译期就不可能通过。</p>
     *
     * <p><b>顺序不可反</b>：必须先把 emitter 注册进桶，再发出 {@code READY}。客户端收到
     * READY 即代表本 emitter 已在桶里，「等 READY 再提交发送」的正确性完全建立在这个顺序上；
     * 反过来发则存在「已收到就绪、事件却还投不进来」的窗口。</p>
     *
     * @param rootSessionId 根会话 ID；根会话自身的订阅与子会话事件都路由到该键
     * @return the emitter to write to
     */
    @Override
    public SseEmitter connect(long rootSessionId) {
        SseEmitter emitter = newEmitter();
        if (!register(rootSessionId, emitter)) {
            completeQuietly(emitter);
            return emitter;
        }
        emitter.onCompletion(() -> {
            remove(rootSessionId, emitter);
            log.info("结束流连接: rootSessionId={}, total={}", rootSessionId, connectedCount());
        });
        emitter.onTimeout(() -> {
            remove(rootSessionId, emitter);
            log.info("流连接超时: rootSessionId={}, total={}", rootSessionId, connectedCount());
            emitter.complete();
        });
        emitter.onError(e -> {
            remove(rootSessionId, emitter);
            log.warn("流连接异常: rootSessionId={}, error={}", rootSessionId, e.getMessage());
        });
        // 注册之后立即发就绪帧：客户端据此判定「可以提交发送」。rootSessionId 是雪花 ID，
        // 转成字符串下发，避免前端 JS 精度截断。
        sendSignal(emitter, SignalEvent.READY, Map.of("rootSessionId", Long.toString(rootSessionId)));
        log.info("建立流连接: rootSessionId={}, total={}", rootSessionId, connectedCount());
        return emitter;
    }

    /**
     * 结束一条流的写入：常规结束走 complete，让容器按 SSE 协议收尾。
     *
     * <p>只用于<b>一次性短命流</b> —— 调用方自己 connect 出来、只承载一次动作（命令审批、
     * 审批后恢复），因此必须在 {@code finally} 里显式收尾，否则浏览器停止读取后
     * 后端仍会保留失效 emitter。</p>
     *
     * <p>会话级订阅流不走这里：它的存亡跟页面挂载 / 卸载走，执行完成 / 失败 / 停止都不关它。</p>
     *
     * @param emitter 待收尾的流
     */
    @Override
    public void finish(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        emitter.complete();
    }

    /** 推送一条框架事件：事件名取自 {@code Event.type()}。 */
    @Override
    public void publish(long rootSessionId, Event event) {
        dispatch(rootSessionId, event.type(), event);
    }

    /** 推送一条业务事件：事件名由调用方显式给出，与框架事件共用同一套分桶与摘流语义。 */
    @Override
    public void publishBusiness(long rootSessionId, String eventName, Object payload) {
        if (eventName == null || eventName.isBlank() || payload == null) {
            return;
        }
        dispatch(rootSessionId, eventName, payload);
    }

    /**
     * 心跳：定期给每条连接发一帧命名事件保活。
     *
     * <p><b>为什么不是注释行</b>：SSE 规范要求客户端忽略注释，且 {@code EventSource} 不暴露
     * 任何读取 API —— 用注释做心跳，客户端完全观测不到，只能靠连接不被回收来判断。命名事件
     * 才让前端的连接健康度可见。</p>
     *
     * <p>包可见：便于单测直接触发（生产由 {@code heartbeatScheduler} 每 30s 驱动，无需等待）。</p>
     */
    void heartbeat() {
        dispatchToAll(SignalEvent.HEARTBEAT.name(), Map.of("timestamp", System.currentTimeMillis()));
    }

    /** 写出单条事件帧。失败直接抛出，摘流与收尾由基类统一处理。 */
    @Override
    protected void write(SseEmitter emitter, String eventName, Object data) throws Exception {
        emitter.send(SseEmitter.event().name(eventName).data(data));
    }

    /**
     * 订阅所属设备：SSE 只在创建它的请求线程上有凭证，因此取当时请求属性里的设备标识。
     *
     * @param emitter 新建的连接
     * @return 设备标识；内部触发的建连返回 {@code null}
     */
    @Override
    protected String deviceIdOf(SseEmitter emitter) {
        return RemoteCredentialResolver.currentDeviceId();
    }

    /** 写失败：先摘流（基类已做），这里把连接以错误方式收尾。 */
    @Override
    protected void onWriteFailure(SseEmitter emitter, Exception cause) {
        try {
            emitter.completeWithError(cause);
        } catch (Exception ignored) {
            // 收尾本身失败无所谓：连接已经不可用，注册表也已清理。
        }
    }

    @Override
    protected void closeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException failure) {
            log.debug("停机关闭 SSE 流失败: error={}", causeSummary(failure));
        }
    }

    /**
     * 发送传输层信号帧（就绪 / 心跳）。
     *
     * <p>失败语义与业务投递一致：只记 debug 并摘掉该流，绝不外抛 —— 连接不可用是预期形态，
     * 不能因为发一帧就绪信号失败就把异常抛给调用方。</p>
     */
    private void sendSignal(SseEmitter emitter, SignalEvent signal, Object data) {
        try {
            emitter.send(SseEmitter.event().name(signal.name()).data(data));
        } catch (Exception e) {
            log.debug("传输信号发送失败，摘除该流: signal={}, error={}", signal, causeSummary(e));
            closeQuietly(emitter);
        }
    }

    /**
     * 创建 emitter；独立成工厂方法便于单测注入 mock，验证回调注册与移除时序。
     * 永不超时（存活依赖 heartbeat + 客户端断开回调）。
     *
     * @return 新的 SSE 连接
     */
    protected SseEmitter newEmitter() {
        return new SseEmitter(0L);
    }

    private void completeQuietly(SseEmitter emitter) {
        closeQuietly(emitter);
    }
}
