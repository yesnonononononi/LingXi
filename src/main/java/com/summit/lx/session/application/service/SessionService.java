package com.summit.lx.session.application.service;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.command.SessionCommand;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.shared.vo.SessionBatchDeleteVO;
import com.summit.lx.shared.vo.SessionMessagePageVO;
import com.summit.lx.shared.vo.SessionTreeVO;
import com.summit.lx.shared.vo.SessionVO;
import java.util.List;

public interface SessionService {
    Result<List<SessionVO>> applicationStates();
    /**
     * 幂等预建草稿会话：前端点「新会话」时调用，同工作空间只会有一个待发草稿。
     *
     * <p><b>为什么幂等</b>：前端可能在切工作空间、刷新页面时重复请求。去重键是
     * {@code session.draft_key}（{@code 'cwd:<hash>'} / {@code 'cwd:none'}，单列唯一索引），
     * 命中就返回既有会话，未命中才建 —— 并发请求撞唯一键时再查一次，仍然返回同一条。</p>
     *
     * <p><b>名称为空不拒绝</b>：预建时还没有提问，名字用默认名「新会话」，
     * 首条消息受理时再按提问内容改名（用户手动改过名的不覆盖）。</p>
     *
     * <p>{@code binding} 是新建会话的初始执行绑定（团队 / 单 Agent）；不传即
     * {@link SessionExecutionBinding#empty()}：非团队、未指定执行体，落库时归一成内置默认智能体。</p>
     *
     * @param input   提问内容，可为空（预建时没有提问）
     * @param cwd     绑定的宿主机工作目录绝对路径，null 表示未选
     * @param binding 初始执行绑定，null 表示空绑定
     * @return 该草稿键对应的会话视图（新建或既有）
     */
    default Result<SessionVO> ensureDraft(String input, String cwd, SessionExecutionBinding binding) {
        return ensureDraft(input, cwd, null, binding);
    }

    /**
     * 幂等预建草稿会话（支持显式指定逻辑归属的项目目录）。
     *
     * @param input      提问内容，可为空（预建时没有提问）
     * @param cwd        绑定的宿主机物理工作目录绝对路径（工作树会话为工作树路径），null 表示未选
     * @param projectDir 逻辑归属的项目目录绝对路径；为空时默认同 {@code cwd}
     * @param binding    初始执行绑定，null 表示空绑定
     * @return 该草稿键对应的会话视图（新建或既有）
     */
    Result<SessionVO> ensureDraft(String input, String cwd, String projectDir, SessionExecutionBinding binding);

    /**
     * 更新会话元数据（名称）。执行绑定的改写请走 {@link #updateExecutionBinding}：
     * 本方法无法表达「解绑到 null」，用 {@code null} 语义会与「不改」混淆。
     */
    Result<Void> update(SessionCommand command);

    /**
     * 整笔覆盖会话的执行绑定（团队 / 单 Agent），{@code null} 表示清空该维。
     *
     * <p><b>一次完整执行生命周期内拒绝更改</b>：{@code CREATED} / {@code RUNNING} /
     * {@code SUSPENDED} 都算进行中 —— 那一轮的编排身份与工具集已在执行快照里固化，恢复不重建。
     * 判据与删除会话同源但更严（{@code SessionExecutionGuard#requireNoUnfinishedExecution}），
     * 前端控件被锁时会提示。</p>
     *
     * @param sessionId 会话 id
     * @param binding   目标绑定
     * @return 改写后的会话视图
     */
    Result<SessionVO> updateExecutionBinding(Long sessionId, SessionExecutionBinding binding);

    Result<Void> del(Long id);

    /**
     * 批量删除会话树（侧栏「批量操作」的落点）。
     *
     * <p><b>逐条复用 {@link #del} 的口径</b>：每条都走整树解析 + 执行闸门 + 叶序短事务，
     * 不新写一条批量 DELETE —— 那样会绕过闸门、漏掉 {@code SessionTreeDeleted} 事件，
     * 留下孤儿文件与指向已删会话的执行行。</p>
     *
     * <p><b>单条失败不中止整批</b>：业务拒绝（仍在执行）计入 {@code failedIds} 后继续下一条。
     * 但这只对**可预期的业务拒绝**成立；数据库异常这类不可恢复的失败直接抛出，
     * 不伪装成「这几条没删掉」。</p>
     *
     * @param ids 会话 id（字符串形态，雪花 id 不经 JSON 数字以免丢精度）
     * @return 成功条数与失败 id 列表
     */
    Result<SessionBatchDeleteVO> batchDel(List<String> ids);

    /** 清空全部会话及其附属数据（含执行、检查点与文件编辑记录）。 */
    Result<Integer> clearAll();

    Result<PageResult<SessionVO>> list(Integer page, Integer pageSize, String cwd);

    /**
     * 批量将领域会话实体装配为展示视图（一次批量取执行状态、置顶态与 Agent 名称，避免 N+1）。
     */
    List<SessionVO> toViews(List<Session> sessions);

    /**
     * 按主键取会话；不存在时抛「会话不存在」（全局处理器转 403）。
     *
     * <p>本地单实例（HC-1）没有归属维度：会话的可见性由「知道 id」承载，
     * 与消息、工作空间一致。</p>
     */
    Result<SessionVO> findById(Long id);

    /**
     * 按雪花主键游标分页拉取会话消息：首屏返回最新的一页，向上翻页返回更早的一页。
     *
     * @param cursor 上一页最老一条消息的 id，为空表示从最新一条开始
     */
    Result<SessionMessagePageVO> messages(Long sessionId, String cursor, Integer size);

    /**
     * 会话树：一次返回根会话 + 其下全部子会话（平铺列表，前端用 {@code id == rootSessionId} 判根），
     * 子会话详情再按 id 请求 {@code /session/{id}/messages}。
     *
     * @param sessionId 根会话 id 或任意子会话 id
     */
    Result<SessionTreeVO> tree(Long sessionId);

    /**
     * 为定时任务创建独立正式会话（{@code source = SCHEDULED}，{@code draft_key = null}），
     * 绝不走草稿去重逻辑。
     */
    Result<SessionVO> createScheduledSession(long scheduledTaskId, String name, String cwd,
                                             SessionExecutionBinding binding);

    /** 按定时任务 ID 查询该任务派生的全部审计会话（按创建时间倒序）。 */
    Result<List<SessionVO>> listByScheduledTask(Long scheduledTaskId);

    /**
     * 某个会话名下挂着的侧栏聊天会话（按创建时间倒序 = 最新在前）。
     *
     * <p><b>侧栏唯一的找回入口</b>：侧栏不进主列表，只能在来源会话里查出来 ——
     * 没有这个方法，侧栏会话重启后虽然在库里，但界面上没有任何路径能打开它。</p>
     */
    Result<List<SessionVO>> listSideChats(Long sourceSessionId);

    /**
     * 删除某个定时任务派生出的全部审计会话（每个根会话连同其分叉子会话一起走会话删除主链路）。
     *
     * <p>审计会话只挂在任务上：会话列表按 {@code source} 过滤掉 {@code SCHEDULED}，
     * 任务一旦删除就再没有任何入口能打开它们，留着只会变成指向已删任务的孤儿行。</p>
     */
    void deleteByScheduledTask(long scheduledTaskId);
}
