package com.summit.dp.turn.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.turn.infrastructure.persistence.po.ChatTurnPO;
import com.summit.dp.turn.infrastructure.persistence.po.ChatTurnTimingAggregatePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/** ChatTurn MyBatis Mapper。 */
@Mapper
public interface ChatTurnMapper extends BaseMapper<ChatTurnPO> {

    /**
     * 崩溃收尸：把仍停留在 ACCEPTED / RUNNING 的轮次条件更新为失败终态并写结束时间。
     *
     * <p>进程崩溃重启后，这些轮次没有任何线程再负责收尾；不收口就会永远显示「执行中」。
     * 条件更新是安全边界：**WAITING 不在条件内** —— 挂起对应框架 SUSPENDED，是可恢复状态，
     * 误标失败会让「待恢复」入口消失。已终态的行同样不在条件内，幂等。</p>
     *
     * <p>状态值全部由 {@link Param} 传入，无任何外部输入拼接。</p>
     *
     * @return 实际被收口的行数
     */
    @Update("UPDATE chat_turn SET status = #{failedStatus}, completed_at = #{completedAt}, version = version + 1 "
            + "WHERE status IN (#{accepted}, #{running})")
    int markOrphansFailed(@Param("failedStatus") String failedStatus,
                          @Param("accepted") String accepted,
                          @Param("running") String running,
                          @Param("completedAt") Instant completedAt);

    /**
     * 锁定本轮正文锚点：把「哪条模型响应是这一轮的最终正文」写成轮次事实。
     *
     * <p>条件更新即幂等：{@code body_anchor_response_id IS NULL} 保证一轮只落一次，后到的调用得 0 行。
     * 刻意<b>不走乐观版本号</b> —— 锚点只服务展示判定，不该与轮次状态机抢同一行的版本，
     * 更不该因为一次并发状态更新就抛错、把同一轮里的提醒整条丢掉。</p>
     *
     * @return 实际写入的行数（0 = 已锚定或轮次不存在）
     */
    @Update("UPDATE chat_turn SET body_anchor_response_id = #{responseId}, updated_at = #{updatedAt} "
            + "WHERE id = #{turnId} AND body_anchor_response_id IS NULL")
    int lockBodyAnchor(@Param("turnId") Long turnId,
                       @Param("responseId") String responseId,
                       @Param("updatedAt") Instant updatedAt);

    /**
     * 按会话聚合「自身轮次」的时序与用量原值（读时现算，不落库）。
     *
     * <p>只取 {@code model_round_count > 0} 的行：没有跑过模型的轮次不参与任何平均，
     * 否则一次因为排队失败的空轮会把平均首 token 拉低。子会话的轮次挂在别的
     * {@code session_id} 上，按本条件天然排除，不会在父子两处各算一遍。</p>
     *
     * <p>空集合下 SUM 返回 NULL，全部包 {@code COALESCE} 成 0；「有没有样本」由
     * {@code timedTurnCount} 与 {@code ttftSampleCount} 表达，不靠 0 值猜。</p>
     */
    @Select("SELECT COUNT(*) AS timedTurnCount, "
            + "COALESCE(SUM(model_ms), 0) AS modelMillis, "
            + "COUNT(ttft_ms) AS ttftSampleCount, "
            + "COALESCE(SUM(ttft_ms), 0) AS ttftMillisSum, "
            + "COALESCE(SUM(generation_ms), 0) AS generationMillis, "
            + "COALESCE(SUM(output_token_count), 0) AS outputTokens, "
            + "COALESCE(SUM(input_token_count), 0) AS inputTokens, "
            + "COALESCE(SUM(cache_tokens), 0) AS cacheTokens "
            + "FROM chat_turn WHERE session_id = #{sessionId} AND model_round_count > 0")
    ChatTurnTimingAggregatePO aggregateTimingBySessionId(@Param("sessionId") Long sessionId);
}
