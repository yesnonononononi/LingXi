package com.summit.dp.instruction.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.dp.instruction.infrastructure.persistence.po.InstructionPredictPO;
import com.summit.dp.instruction.infrastructure.persistence.po.InstructionSamplePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface InstructionMapper extends BaseMapper<InstructionPredictPO> {

    /**
     * 记一次采纳：只认第一次（{@code accepted_at IS NULL}），重复上报幂等。
     *
     * <p>{@code update_time} 显式写：本表的该列没有 {@code ON UPDATE CURRENT_TIMESTAMP}
     * （行以插入为主），接受上报是它唯一会被更新的场景。</p>
     *
     * @return 实际更新行数；0 表示已采纳过、预测行不存在或轮次已过期
     */
    @Update("UPDATE instruction_predict SET accepted_at = CURRENT_TIMESTAMP, update_time = CURRENT_TIMESTAMP"
            + " WHERE session_id = #{sessionId} AND turn_id = #{turnId} AND accepted_at IS NULL")
    int markAccepted(@Param("sessionId") Long sessionId, @Param("turnId") Long turnId);

    /**
     * 取最近 N 条预测并带上「该会话下一轮的首条用户消息」，一次查询完成对齐。
     *
     * <p>为什么不用 Java 侧逐行回查下一轮：那是最典型的 N+1（N 条预测 = 2N 次查询），
     * 而这里只需要 join 一个相关子查询。取 {@code MIN(id)} 而不是 {@code MIN(turn_id)}：
     * 同一轮可能有多条 USER 行（补充要求），首条才是用户真正说的第一句话。</p>
     *
     * <p>{@code LEFT JOIN}：最后一轮还没有下文，那是「尚未评估」不是「预测错了」，
     * 必须保留这类样本供接受率统计使用。</p>
     */
    @Select("SELECT p.prompt_version AS promptVersion, p.accepted_at AS acceptedAt,"
            + " p.next_instruction AS prediction, nu.content AS actualPayload"
            + " FROM instruction_predict p"
            + " LEFT JOIN session_message nu ON nu.id = ("
            + "   SELECT MIN(m.id) FROM session_message m"
            + "   WHERE m.session_id = p.session_id AND m.turn_id > p.turn_id AND m.type = 'USER')"
            + " ORDER BY p.id DESC LIMIT #{limit}")
    List<InstructionSamplePO> selectRecentSamples(@Param("limit") int limit);
}
