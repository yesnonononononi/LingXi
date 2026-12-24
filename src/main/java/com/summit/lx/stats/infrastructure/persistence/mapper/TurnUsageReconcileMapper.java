package com.summit.lx.stats.infrastructure.persistence.mapper;

import com.summit.lx.stats.infrastructure.persistence.po.TokenUsageLedgerPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/** 账本对账查询：把 {@code chat_turn} 的当前用量与账本已计入用量比出差集。 */
@Mapper
public interface TurnUsageReconcileMapper {

    /**
     * 找出还未与账本对齐的轮次（投影就是账本行的形状）。
     *
     * <p>几个细节都不能省：</p>
     * <ul>
     *   <li><b>判据是比较值，不是「处理过没有」</b>：重复触发时第二次返回空集，
     *       同一轮在 resume 之后用量变大时又会重新出现 —— 这正是我们要的语义。</li>
     *   <li><b>{@code COALESCE(..., 0)} 对齐空值</b>：账本列是 {@code NOT NULL DEFAULT 0}，
     *       若这里直接拿 {@code NULL} 去比，条件恒为 {@code UNKNOWN}，那一行永远结算不掉。</li>
     *   <li><b>本地日放在派生表里算再取别名</b>：H2 不认「选择列表表达式」与「其它位置表达式」
     *       等价，同一表达式写两遍就会报「必须在 GROUP BY 列表里」。</li>
     *   <li><b>只取需要结算的行</b>：{@code total_token_count IS NULL} 的轮次是「未采集到」，
     *       不是 0，计入只会凭空造出用量。</li>
     *   <li><b>跳过会话分叉复制出的轮次</b>（{@code branch_source_turn_id IS NOT NULL}）：
     *       分叉会整组复制历史轮次并保留各自的用量列（历史要能看），但它们不是新发生的消耗；
     *       复制行主键是新的、账本里查不到，不加这个谓词就会把同一笔用量再算一遍。</li>
     *   <li><b>维度与用量同一趟抄下来</b>：{@code session} 用 LEFT JOIN —— 会话行缺失时
     *       （理论上删会话会连带删轮次，但历史数据可能有洞）来源按 {@code USER}、非子代理，
     *       绝不能因为维度读不到就把这一轮的用量丢掉。</li>
     *   <li><b>清空水位之前的轮次不再结算</b>：用户重置过统计后，这些轮次已经不该回到账本 ——
     *       删账本容易，难的是删完不被下一次对账原样写回来。</li>
     *   <li><b>终态时刻与用时也算差异</b>：resume 后未再调模型就收口（审批失败、取消）的轮次，
     *       Token 一列没变但 {@code completed_at} 变了 —— 不计入差集的话，账本里的归属日与
     *       {@code task_millis} 会永远停在上一次收口的值，最长任务用时被低估。</li>
     *   <li><b>不要把账本列改回 {@code NULL}</b>：{@code updateById} 只写非空字段，
     *       把 {@code NULL} 也算作差异会让这些行永远处于待结算状态；负耗时（时钟回拨）在领域侧
     *       会归空，同样不得触发差异，否则该行每次对账都会被反复重结。</li>
     * </ul>
     *
     * @param tzOffsetMinutes UTC 换算到结算本地日要加的分钟数（东八区 = 480）
     * @param clearedAt      清空水位（UTC）；终态时刻不晚于它的轮次不再结算，{@code null} 表示从未清空
     * @return 待结算行，按轮次 id 升序
     */
    @Select("SELECT t.turn_id AS turn_id, t.session_id AS session_id, t.stat_day AS stat_day,"
            + " t.total_tokens AS total_tokens, t.input_tokens AS input_tokens,"
            + " t.output_tokens AS output_tokens, t.cache_tokens AS cache_tokens,"
            + " t.reasoning_tokens AS reasoning_tokens, t.task_millis AS task_millis,"
            + " t.completed_at AS completed_at, t.model_name AS model_name,"
            + " t.workspace_cwd AS workspace_cwd, t.session_source AS session_source,"
            + " t.sub_agent AS sub_agent"
            + " FROM ("
            + " SELECT c.id AS turn_id, c.session_id AS session_id,"
            + " CAST(CAST(DATEADD('MINUTE', #{tzOffsetMinutes}, c.completed_at) AS DATE) AS VARCHAR)"
            + " AS stat_day,"
            + " COALESCE(c.total_token_count, 0) AS total_tokens,"
            + " COALESCE(c.input_token_count, 0) AS input_tokens,"
            + " COALESCE(c.output_token_count, 0) AS output_tokens,"
            + " COALESCE(c.cache_tokens, 0) AS cache_tokens,"
            + " COALESCE(c.reasoning_tokens, 0) AS reasoning_tokens,"
            + " DATEDIFF('MILLISECOND', c.started_at, c.completed_at) AS task_millis,"
            + " c.completed_at AS completed_at,"
            + " c.model_name AS model_name,"
            + " s.cwd AS workspace_cwd,"
            + " COALESCE(s.source, 'USER') AS session_source,"
            + " CASE WHEN s.root_session_id <> 0 THEN TRUE ELSE FALSE END AS sub_agent,"
            + " l.total_tokens AS settled_total_tokens,"
            + " l.input_tokens AS settled_input_tokens,"
            + " l.output_tokens AS settled_output_tokens,"
            + " l.cache_tokens AS settled_cache_tokens,"
            + " l.reasoning_tokens AS settled_reasoning_tokens"
            + " FROM chat_turn c"
            + " LEFT JOIN token_usage_ledger l ON l.turn_id = c.id"
            + " LEFT JOIN session s ON s.id = c.session_id"
            + " WHERE c.total_token_count IS NOT NULL"
            + " AND c.completed_at IS NOT NULL"
            + " AND c.branch_source_turn_id IS NULL"
            + " AND (#{clearedAt,jdbcType=TIMESTAMP} IS NULL"
            + " OR c.completed_at > #{clearedAt,jdbcType=TIMESTAMP})"
            + " AND (l.turn_id IS NULL"
            + " OR l.total_tokens <> COALESCE(c.total_token_count, 0)"
            + " OR l.input_tokens <> COALESCE(c.input_token_count, 0)"
            + " OR l.output_tokens <> COALESCE(c.output_token_count, 0)"
            + " OR l.cache_tokens <> COALESCE(c.cache_tokens, 0)"
            + " OR l.reasoning_tokens <> COALESCE(c.reasoning_tokens, 0)"
            + " OR l.completed_at IS NULL"
            + " OR l.completed_at <> c.completed_at"
            + " OR (DATEDIFF('MILLISECOND', c.started_at, c.completed_at) >= 0"
            + " AND (l.task_millis IS NULL"
            + " OR l.task_millis <> DATEDIFF('MILLISECOND', c.started_at, c.completed_at))))"
            + " ) t"
            + " ORDER BY t.turn_id")
    List<TokenUsageLedgerPO> findPending(@Param("tzOffsetMinutes") int tzOffsetMinutes,
                                         @Param("clearedAt") Instant clearedAt);
}
