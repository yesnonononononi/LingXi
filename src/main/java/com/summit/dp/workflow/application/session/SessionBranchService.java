package com.summit.dp.workflow.application.session;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.SessionVO;

/** 会话分叉：以某一轮为界，把该轮及之前的历史复制成一个新的独立会话。 */
public interface SessionBranchService {

    /**
     * 分叉会话。
     *
     * @param sessionId 源会话
     * @param turnId    分叉点轮次（复制范围含它自己）
     * @return 新建的分叉会话
     */
    Result<SessionVO> branch(Long sessionId, Long turnId);
}
