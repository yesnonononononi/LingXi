package com.summit.lx.session.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionMessagePO;
import com.summit.lx.session.infrastructure.persistence.po.SessionUserTextMatchPO;
import com.summit.lx.session.infrastructure.persistence.po.SessionUserTextPO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 会话纯用户消息检索投影 Mapper。
 */
@Mapper
public interface SessionUserTextMapper extends BaseMapper<SessionUserTextPO> {

    /**
     * 幂等批量写入（H2 {@code MERGE INTO ... KEY (message_id)}）：
     * 既供常规追加写入，也供启动期存量回填安全重入。
     */
    @Insert("<script>"
            + "MERGE INTO session_user_text (message_id, session_id, turn_id, plain_text) KEY (message_id) VALUES "
            + "<foreach collection='rows' item='row' separator=','>"
            + "(#{row.messageId}, #{row.sessionId}, #{row.turnId}, #{row.plainText})"
            + "</foreach>"
            + "</script>")
    int upsertBatch(@Param("rows") List<SessionUserTextPO> rows);

    /**
     * 按规整后的 LIKE 模式检索纯用户消息命中（按消息主键倒序 = 最新命中在前）。
     *
     * <p>与主列表口径保持同源：仅匹配根会话、非草稿、非隐藏来源（定时任务 / 侧栏），
     * 并用 {@code LIMIT} 封顶扫描输出，防止高频单字把内存打满。</p>
     */
    @Select("SELECT u.session_id, u.message_id FROM session_user_text u"
            + " JOIN session s ON s.id = u.session_id"
            + " WHERE s.root_session_id = #{root}"
            + " AND s.draft_key IS NULL"
            + " AND s.source NOT IN (" + SessionMapper.HIDDEN_SOURCES + ")"
            + " AND u.plain_text LIKE #{pattern} ESCAPE '\\'"
            + " ORDER BY u.message_id DESC LIMIT #{limit}")
    List<SessionUserTextMatchPO> searchMatches(@Param("root") long rootSessionId,
                                               @Param("pattern") String pattern,
                                               @Param("limit") int limit);

    /** 统计当前投影表行数，用于启动回填快速判空。 */
    @Select("SELECT COUNT(*) FROM session_user_text")
    long countAll();

    /**
     * 分批拉取尚未进入投影表的存量根会话纯用户消息（按主键升序游标推进）。
     */
    @Select("SELECT m.id, m.session_id, m.turn_id, m.content FROM session_message m"
            + " JOIN session s ON s.id = m.session_id"
            + " WHERE m.type = 'USER'"
            + " AND m.id > #{afterId}"
            + " AND s.root_session_id = #{root}"
            + " AND s.draft_key IS NULL"
            + " AND s.source NOT IN (" + SessionMapper.HIDDEN_SOURCES + ")"
            + " ORDER BY m.id ASC LIMIT #{limit}")
    List<SessionMessagePO> selectBackfillBatch(@Param("root") long rootSessionId,
                                               @Param("afterId") long afterId,
                                               @Param("limit") int limit);
}
