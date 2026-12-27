package com.summit.lx.session.infrastructure.persistence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.session.infrastructure.persistence.po.ExecutorAgentRefCountPO;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

@Mapper
public interface SessionMapper extends BaseMapper<SessionPO> {

    /**
     * 不进主会话列表的会话来源：定时任务审计会话（{@code SCHEDULED}）与侧栏聊天会话（{@code SIDE}）。
     *
     * <p>注解里只能放编译期常量，无法引用 {@code SessionSource#name()}，故此处与
     * {@link com.summit.lx.session.domain.model.SessionSource} 必须同步维护。
     * 新增「默认不进列表」的来源时改这一处即可，分页与计数同源。</p>
     */
    String HIDDEN_SOURCES = "'SCHEDULED', 'SIDE'";

    /** 未终结执行状态（进行中 + 挂起）：判「最新一次未终结执行」时的筛选集。 */
    String ACTIVE_STATUS_LIST = "(" + ExecutionStatusCodes.CREATED + "," + ExecutionStatusCodes.RUNNING
            + "," + ExecutionStatusCodes.SUSPENDED + ")";

    /** 真正在跑的状态（{@code CREATED} / {@code RUNNING}）；挂起不算，与 {@code SessionVO.runStatus} 同口径。 */
    String RUNNING_STATUS_LIST = "(" + ExecutionStatusCodes.CREATED + "," + ExecutionStatusCodes.RUNNING + ")";

    /** 「根会话自身或任一委派子会话仍在进行」：侧栏运行标记把子会话的运行态算在父行上，排序必须认同一份判据。 */
    String ROOT_OR_SUB_RUNNING_SQL = "(SELECT e.status FROM execution e WHERE e.session_id = s.id"
            + " AND e.status IN " + ACTIVE_STATUS_LIST + " ORDER BY e.id DESC LIMIT 1) IN " + RUNNING_STATUS_LIST
            + " OR EXISTS (SELECT 1 FROM session c JOIN execution e2 ON e2.session_id = c.id"
            + " WHERE c.root_session_id = s.id AND e2.status IN " + RUNNING_STATUS_LIST
            + " AND e2.id = (SELECT MAX(e3.id) FROM execution e3 WHERE e3.session_id = c.id"
            + " AND e3.status IN " + ACTIVE_STATUS_LIST + "))";

    /**
     * 排序必须先于分页；最新进行态与展示口径一致，避免历史运行记录把挂起会话置顶。
     *
     * <p><b>置顶排在最前一级</b>：pin 是用户的显式意图，进行中只是瞬时状态 ——
     * 反过来的话，用户 pin 的会话会被任何一次运行中的其它会话压下去，pin 看起来没生效。</p>
     *
     * <p><b>{@code s.id DESC} 是全序的最后一级，不能删</b>：offset 分页的正确性只依赖
     * 「排序键两两可比且无并列」。删掉它，排序键相同的两行在两次查询里的先后 H2 不保证，
     * 同一行会同时出现在第 1 页和第 2 页，或者两页都漏掉。</p>
     *
     * <p><b>草稿会话不进列表</b>：{@code draft_key} 非空即「点了新会话但还没发过消息」的暂存位，
     * 每工作空间至多一条，列表里常驻一条「新会话」既占位又误导。首条消息受理时 {@code draft_key}
     * 被置 NULL，它自然成为普通会话出现在列表里 —— 所以判据只认 {@code draft_key}，
     * 不能看名字（用户能把草稿改名）也不能看 {@code name_auto}（改名后仍是草稿）。</p>
     *
     * <p><b>组内次序按 {@code last_activity_time}，不按 {@code update_time}</b>：后者是行写入时间，
     * 点开一条未读会话、置顶、改名都会刷新它，而且后续轮次写消息却不动 session 行——
     * 拿它排就会把「刚被点开的旧会话」顶到最前，同时让「一直在聊的会话」沉淀在下面。</p>
     *
     * <p><b>「进行中」含委派子会话</b>：侧栏给父行打运行标记时把子会话的运行态也算上
     * （见 {@code utils/sessionIndicator.ts}），排序若只看根会话自身的执行，就会出现
     * 「行上挂着运行柱、却沉在旧会话后面」的错位。判据同 {@code SessionVO.runStatus}：
     * 该会话最新一次未终结执行（{@code CREATED} / {@code RUNNING} / {@code SUSPENDED} 目录中 id 最大者）
     * 落在 {@code CREATED} / {@code RUNNING} 才算；挂起不算。</p>
     */
    @Select("<script>"
            + "SELECT s.* FROM session s WHERE s.root_session_id = #{root} AND s.draft_key IS NULL"
            + " AND s.source NOT IN (" + HIDDEN_SOURCES + ")"
            + "<if test='cwd != null and cwd != \"\"'> AND s.cwd = #{cwd}</if>"
            + " ORDER BY CASE WHEN s.is_pinned THEN 0 ELSE 1 END,"
            + " CASE WHEN " + ROOT_OR_SUB_RUNNING_SQL + " THEN 0 ELSE 1 END,"
            + " s.last_activity_time DESC, s.id DESC LIMIT #{size} OFFSET #{offset}"
            + "</script>")
    List<SessionPO> selectRootPage(@Param("root") long rootSessionId, @Param("cwd") String cwd,
                                   @Param("offset") long offset, @Param("size") long size);

    /**
     * 与 {@link #selectRootPage} 必须保持同一谓词：total 多算草稿会话会让最后一页凭空少一行，
     * 前端按页拉取时表现为「明明有下一页却拿不到」。
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM session WHERE root_session_id = #{root} AND draft_key IS NULL"
            + " AND source NOT IN (" + HIDDEN_SOURCES + ")"
            + "<if test='cwd != null and cwd != \"\"'> AND cwd = #{cwd}</if>"
            + "</script>")
    long countRoot(@Param("root") long rootSessionId, @Param("cwd") String cwd);

    /**
     * 按会话名称包含匹配主列表可见根会话，排序口径与 {@link #selectRootPage} 完全一致。
     */
    @Select("SELECT s.* FROM session s WHERE s.root_session_id = #{root} AND s.draft_key IS NULL"
            + " AND s.source NOT IN (" + HIDDEN_SOURCES + ")"
            + " AND LOWER(s.name) LIKE #{pattern} ESCAPE '\\'"
            + " ORDER BY CASE WHEN s.is_pinned THEN 0 ELSE 1 END,"
            + " CASE WHEN " + ROOT_OR_SUB_RUNNING_SQL + " THEN 0 ELSE 1 END,"
            + " s.last_activity_time DESC, s.id DESC LIMIT #{limit}")
    List<SessionPO> searchRootByName(@Param("root") long rootSessionId,
                                     @Param("pattern") String pattern,
                                     @Param("limit") int limit);

    /**
     * 按会话 ID 集合读取主列表可见根会话，排序口径与 {@link #selectRootPage} 完全一致。
     */
    @Select("<script>"
            + "SELECT s.* FROM session s WHERE s.root_session_id = #{root} AND s.draft_key IS NULL"
            + " AND s.source NOT IN (" + HIDDEN_SOURCES + ")"
            + " AND s.id IN "
            + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
            + " ORDER BY CASE WHEN s.is_pinned THEN 0 ELSE 1 END,"
            + " CASE WHEN " + ROOT_OR_SUB_RUNNING_SQL + " THEN 0 ELSE 1 END,"
            + " s.last_activity_time DESC, s.id DESC LIMIT #{limit}"
            + "</script>")
    List<SessionPO> selectRootByIdsOrdered(@Param("root") long rootSessionId,
                                           @Param("ids") Collection<Long> ids,
                                           @Param("limit") int limit);

    /** 按定时任务 ID 查询关联的根审计会话（按创建时间倒序）。 */
    @Select("SELECT * FROM session WHERE scheduled_task_id = #{taskId} AND root_session_id = #{root}"
            + " ORDER BY create_time DESC, id DESC")
    List<SessionPO> selectByScheduledTask(@Param("taskId") Long scheduledTaskId, @Param("root") long rootSessionId);

    /**
     * 会话树：一次拿到根会话自身 + 其下全部子会话，平铺返回。
     * 走主键与 idx_root_session_id 两次常量等值查找；根会话保持 root_session_id = 0 语义，
     * 会话列表分页才能继续走 root_session_id = 0 的等值索引（避免列与列比较退化为全索引扫描）。
     */
    @Select("SELECT * FROM session WHERE id = #{root} OR root_session_id = #{root} ORDER BY id ASC")
    List<SessionPO> selectSessionTree(@Param("root") Long rootSessionId);

    /**
     * 按 (root_session_id, agent_id) 取最新一条委派子会话，走 idx_root_agent 联合索引。
     *
     * <p>{@code LIMIT 1} 与 {@code ORDER BY id DESC} 兜住「历史数据存在重复子会话」的情形：
     * 复用语义下只可能也应该复用最近在用的那个。参数由绑定传入，无拼接。</p>
     */
    @Select("SELECT * FROM session WHERE root_session_id = #{root} AND agent_id = #{agentId}"
            + " ORDER BY id DESC LIMIT 1")
    SessionPO selectLatestByRootAndAgent(@Param("root") Long rootSessionId, @Param("agentId") Long agentId);

    /**
     * 同根同 Agent 的下一个子会话序号：{@code MAX(seq)+1}，一行都没有时为 1。
     *
     * <p>调用方必须已经在同一根会话的控制锁内（与 {@code registerPendingChild} 同一把），
     * 否则两路并发会读到同一个 max —— 唯一的兜底是唯一索引，但那时冲突已经落到库里了。</p>
     */
    @Select("SELECT COALESCE(MAX(seq), 0) + 1 FROM session WHERE root_session_id = #{root} AND agent_id = #{agentId}")
    int selectNextSeqByRootAndAgent(@Param("root") Long rootSessionId, @Param("agentId") Long agentId);

    /**
     * 一批 Agent 各自被多少个会话用作执行体（删除 Agent 前的引用计数）。
     *
     * <p>只返回有引用的那些 Agent：一条 SQL 覆盖整批，批量删除不做逐个往返。
     * 只看会话级的执行绑定列，不看 {@code agent_id}（那一列是子会话归属关系）。</p>
     *
     * @param agentIds 待查 Agent id，调用前保证非空（空集合会拼出非法 {@code IN ()})
     */
    @Select("<script>SELECT executor_agent_id, COUNT(*) AS session_count FROM session"
            + " WHERE executor_agent_id IN "
            + "<foreach collection='agentIds' item='agentId' open='(' separator=',' close=')'>#{agentId}</foreach>"
            + " GROUP BY executor_agent_id</script>")
    List<ExecutorAgentRefCountPO> countByExecutorAgents(@Param("agentIds") Collection<Long> agentIds);

    /**
     * 依附在这批会话上的侧栏聊天会话 id。
     *
     * <p>删除级联专用：侧栏会话 {@code root_session_id = 0}，不在任何会话树里，只能按
     * {@code side_source_session_id} 反查。只取 id，不读正文 —— 删除路径不需要会话内容。</p>
     *
     * @param sourceIds 会话树内的全部会话 id（含子会话，侧栏可以挂在子会话上）
     */
    @Select("<script>SELECT id FROM session WHERE side_source_session_id IN "
            + "<foreach collection='sourceIds' item='sourceId' open='(' separator=',' close=')'>#{sourceId}</foreach>"
            + "</script>")
    List<Long> selectSideIdsBySourceIds(@Param("sourceIds") Collection<Long> sourceIds);

    /**
     * 某个会话名下挂着的侧栏聊天会话（按 id 倒序 = 最新在前）。
     *
     * <p>侧栏不进主列表，这是它唯一的找回入口：从来源会话点开侧栏时才查。</p>
     */
    @Select("SELECT * FROM session WHERE side_source_session_id = #{sourceSessionId} ORDER BY id DESC")
    List<SessionPO> selectSideSessionsBySourceId(@Param("sourceSessionId") Long sourceSessionId);
}
