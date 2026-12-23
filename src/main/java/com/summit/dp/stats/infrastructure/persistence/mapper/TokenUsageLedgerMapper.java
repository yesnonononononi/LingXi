package com.summit.dp.stats.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageLedgerPO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 账本表的基础 CRUD，外加统计读侧的两条取行查询。 */
@Mapper
public interface TokenUsageLedgerMapper extends BaseMapper<TokenUsageLedgerPO> {

    /**
     * 取全量账本行（含定时任务与子代理）。
     *
     * <p><b>为什么读行而不是让 SQL 分组</b>：切天要按生效业务时区把 UTC 终态时刻换成本地日，
     * 而 SQL 只能带一个固定偏移去凑 —— 跨夏令时那几天会把轮次切到隔壁日。单机账本规模
     * 在数千到数万行，读回来在领域里分桶是毫秒级，且与热力图、分布图共用同一份切天规则。</p>
     */
    @Select("SELECT turn_id, session_id, stat_day, input_tokens, output_tokens, total_tokens,"
            + " cache_tokens, reasoning_tokens, task_millis, completed_at, model_name, workspace_cwd,"
            + " session_source, is_sub_agent AS sub_agent"
            + " FROM token_usage_ledger"
            + " ORDER BY turn_id")
    List<TokenUsageLedgerPO> findAllRows();

    /**
     * 取手动口径的账本行：剔除定时任务审计会话与子代理轮次。
     *
     * <p>侧栏会话（{@code SIDE}）留在里面：它是用户主动发起的旁路对话，不是自动化消耗。</p>
     */
    @Select("SELECT turn_id, session_id, stat_day, input_tokens, output_tokens, total_tokens,"
            + " cache_tokens, reasoning_tokens, task_millis, completed_at, model_name, workspace_cwd,"
            + " session_source, is_sub_agent AS sub_agent"
            + " FROM token_usage_ledger"
            + " WHERE session_source <> 'SCHEDULED' AND is_sub_agent = FALSE"
            + " ORDER BY turn_id")
    List<TokenUsageLedgerPO> findManualRows();

    /**
     * 清空账本（重置 Token 用量统计）。
     *
     * <p>账本平时只增不删（删会话不代表没花过），只有用户显式重置统计才走这条路径。
     * 清空后靠 {@code token_usage_summary.cleared_at} 水位挡住「下一次对账把旧轮次写回来」。</p>
     *
     * @return 被删除的行数
     */
    @Delete("DELETE FROM token_usage_ledger")
    int deleteAllRows();
}
