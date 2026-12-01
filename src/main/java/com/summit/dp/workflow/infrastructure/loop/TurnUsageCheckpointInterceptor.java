package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.event.TokenInfo;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.turn.application.service.ChatTurnService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 每轮结束把执行的**累计用量滚动覆盖写**到轮次上：崩溃时最多丢掉正在跑的那一轮。
 *
 * <h2>为什么需要这一层</h2>
 *
 * <p>轮次用量原本只有两个写入时机 —— 框架终态事件（{@code ChatTurnRuntimeListener}）与终态收口脚本
 * （{@code ExecutionLifecycleProjection}）。两者都以「执行已经终结」为前提，因此<b>进程在运行中崩溃时
 * 一次都不会发生</b>：{@code chat_turn} 的用量列停在 {@code NULL}，而用户账本的结算 SQL 明确要求
 * {@code total_token_count IS NOT NULL}，这一轮就直接从账本里消失了 —— 表现为「崩溃那次执行白跑」。</p>
 *
 * <p>框架只能保证在检查点保存时把用量写进快照，而运行期它不逐轮保存检查点（每轮序列化一次
 * 执行对象，实测几十毫秒）。真正的落点在框架给出的每轮扩展点上：
 * {@link LoopInterceptor#onLoopEnd} 的契约原文就是「应用可以在这里持久化检查点，运行时不逐轮持久化」。
 * 这里持久化的是<b>用量这一列</b>（一次轻量 UPDATE），不是整份检查点。</p>
 *
 * <h2>口径与幂等</h2>
 *
 * <ul>
 *   <li><b>覆盖写，不是累加</b>：写入值是「该执行至今的累计用量」，与终态事件写的是同一份事实，
 *       所以崩溃补偿、resume 后再跑、重复触发都不会把同一轮算两遍（{@code ChatTurn#refreshUsage} 语义）。</li>
 *   <li><b>未采集到就不写</b>：{@code tokenUsage} 为 null、或累计总量还是 0（本轮还没调过模型），
 *       一律跳过 —— 写 0 会把「未知」变造成「确实是 0」，账本与面板都按「null = 未知」渲染。</li>
 *   <li><b>只写用量</b>：状态与结束时间仍由终态事件与收尸钩子负责，本类不碰轮次状态机，
 *       所以它中途写过的行依旧是「运行中」，不影响单飞判定与活跃轮次查询。</li>
 * </ul>
 *
 * <h2>失败语义</h2>
 *
 * <p>失败只记日志（{@code catchErr()} 取默认值也不会让主循环失败）：这是为崩溃兜底的旁路记录，
 * 丢掉它的后果是「这一轮退化成原来的行为（只有终态才入账）」，而绝不该让一次正常执行失败。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnUsageCheckpointInterceptor implements LoopInterceptor {

    /**
     * 排在 {@code ActiveLoopContextPublisher}（100）之后。
     *
     * <p>两者没有依赖关系，取更大值只是让「谁先谁后」在日志与调试里稳定可读，不靠注册顺序碰运气。</p>
     */
    private static final int ORDER = 200;

    private final ChatTurnService chatTurnService;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public InterceptorResult onLoopEnd(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        TokenInfo usage = TokenInfo.from(execution.getTokenUsage());
        if (usage == null || usage.totalTokenCount() == null || usage.totalTokenCount() <= 0) {
            // 还没消耗过模型调用：没有可滚动落库的量，也不拿 0 覆盖「未采集到」。
            return InterceptorResult.NONE;
        }
        try {
            chatTurnService.refreshUsage(execution.getId(),
                    toLong(usage.inputTokenCount()), toLong(usage.outputTokenCount()),
                    toLong(usage.totalTokenCount()), toLong(usage.cacheTokens()),
                    toLong(usage.reasoningTokens()),
                    ExecutionEventMetadata.parseRootSessionId(execution.eventMetaData()));
        } catch (RuntimeException failure) {
            log.warn("每轮滚动落库用量失败（不影响执行，终态仍会覆盖写入）: executionId={}, error={}",
                    execution.getId(), failure.toString());
        }
        return InterceptorResult.NONE;
    }

    /** 框架用量是 {@code Integer}，轮次是 BIGINT（{@code Long}）；null 原样透传，不得当成 0。 */
    private static Long toLong(Integer value) {
        return value == null ? null : value.longValue();
    }
}
