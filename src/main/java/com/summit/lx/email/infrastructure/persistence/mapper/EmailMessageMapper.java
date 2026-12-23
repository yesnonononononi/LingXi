package com.summit.lx.email.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.lx.email.infrastructure.persistence.po.EmailMessagePO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;

/**
 * Email MyBatis Mapper（生成骨架）
 */
@Mapper
public interface EmailMessageMapper extends BaseMapper<EmailMessagePO> {

    /**
     * 统计该执行登记的「请求回信」中还有多少封没被回应。
     *
     * <p><b>等待判据只有这一处实现</b>：已登记等待 {@code q.await_reply_execution_id = 执行 id}
     * 且“尚无回应”。回应必须同时满足三个条件：
     * ① 落在等待者自己的信箱（同一根会话 × 等待者会话）；
     * ② 来自等待对象（请求邮件的收件会话，即主理人所在会话）；
     * ③ 排在请求邮件之后（按 {@code create_at, id} 升序，与既有投递口径一致）。
     * </p>
     *
     * <p><b>“已收到”是执行级归属，不是信箱级</b>：两份请求可能落在同一个邮箱（同一子会话反复等回信），
     * 因此认回支要求 {@code claim_execution_id = 本执行}（交付后不易主），
     * 本轮已注入支要求 {@code r.id IN （本执行本轮已投递清单）}（执行私有属性）。
     * 归属列是 {@code VARCHAR(64)}，故按字符串比较，不做数值 CAST。</p>
     *
     * <p><b>本轮已注入清单为空时只在 SQL 里省略这一支</b>（{@code <if>}），绝不短路成“不等待”：
     * 那会把正在等回信的执行直接判成可以收尾。</p>
     *
     * @param executionId        等待回信的执行 id（数值列 {@code await_reply_execution_id}）
     * @param executionIdStr     同一执行 id 的字符串形态（与 {@code claim_execution_id} 比较用）
     * @param deliveredInRound   本执行本轮已注入的回执未落库邮件 id；空集合只省略该支
     * @return 尚未被回应的请求邮件封数
     */
    @Select({"<script>",
            "SELECT COUNT(*) FROM email_message q",
            "JOIN email q_mb ON q_mb.id = q.email_id",
            "WHERE q.await_reply_execution_id = #{executionId}",
            " AND NOT EXISTS (",
            "  SELECT 1 FROM email w_mb",
            "  JOIN email_message r ON r.email_id = w_mb.id",
            "  LEFT JOIN email_message_receipt rc ON rc.message_id = r.id",
            "  WHERE w_mb.workflow_execution_id = q_mb.workflow_execution_id",
            "   AND w_mb.recipient_session_id = q.sender_session_id",
            "   AND r.sender_session_id = q_mb.recipient_session_id",
            "   AND (r.create_at > q.create_at OR (r.create_at = q.create_at AND r.id > q.id))",
            "   AND ((rc.delivered_at IS NOT NULL AND rc.claim_execution_id = #{executionIdStr})",
            "<if test='deliveredInRound != null and deliveredInRound.size() > 0'>",
            "    OR r.id IN <foreach collection='deliveredInRound' item='messageId' open='(' separator=',' close=')'>#{messageId}</foreach>",
            "</if>",
            "   )",
            " )",
            "</script>"})
    int countUnansweredReplyRequests(@Param("executionId") long executionId,
                                    @Param("executionIdStr") String executionIdStr,
                                    @Param("deliveredInRound") Collection<Long> deliveredInRound);
}
