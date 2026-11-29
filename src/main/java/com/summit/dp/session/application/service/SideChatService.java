package com.summit.dp.session.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.SideChatVO;

/**
 * 侧栏聊天会话入口：以某个会话（根或子）的已提交上下文为基架，开一条独立执行的旁路对话。
 *
 * <p><b>为什么能「不打断」</b>：侧栏是正式会话行且 {@code root_session_id = 0}，在
 * {@code SessionExecutionRegistry} 里有自己的根单飞资格，受理准入按 sessionId 判定 ——
 * 来源会话在跑还是挂着等审批，都不拦侧栏，侧栏占槽也不影响来源会话。
 * 上下文只读来源会话已落库的 {@code session_context} 快照，不触碰它的内存状态。</p>
 *
 * <p><b>边界</b>：不打断说的是执行与上下文隔离，不是副作用隔离 ——
 * 侧栏继承工作空间与全局权限，改文件、跑命令会和来源会话抢同一份工作区。</p>
 */
public interface SideChatService {

    /**
     * 创建侧栏聊天会话。
     *
     * <p>三条固定语义：①{@code root_session_id = 0}（独立根，绝不能填来源会话 id，
     * 否则会被 {@code Session#isSubSession()} 认成子代理会话，进入根视图与唤醒链）；
     * ②{@code source = SIDE}（不进主列表、不参与置顶、不能再开侧栏）；
     * ③{@code side_source_session_id = 来源会话 id}（写一次即定，删除时按它连带清理）。</p>
     *
     * @param sourceSessionId 来源会话 id，可以是根会话也可以是子代理会话
     * @return 新建的侧栏会话视图，附带「继承自来源会话进行中第几轮」的信息
     */
    Result<SideChatVO> create(Long sourceSessionId);
}
