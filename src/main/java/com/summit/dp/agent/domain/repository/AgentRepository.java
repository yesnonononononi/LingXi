package com.summit.dp.agent.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agent.domain.model.Agent;

import java.util.Collection;
import java.util.Optional;

/** Agent 领域仓储（生成骨架） */
public interface AgentRepository extends RepositoryTemplate<Agent, Long> {

    /** 按标识集合批量查询（生成骨架，供应用层 queryIn 使用） */
    Collection<Agent> findList(Collection<Long> ids);

    /**
     * 可被委派的通用子代理池：{@code delegatable = TRUE} 的全部 Agent。
     *
     * <p>它只服务「非团队会话的目标目录」与委派目标校验。团队会话的委派目标来自团队名单，
     * 不经过这里 —— 两个来源不能混，否则团队里未标记通用的成员会凭空消失。</p>
     */
    Collection<Agent> findDelegatable();

    /** 按内置主键查出厂自带的 Agent；启动期种子靠它判重。 */
    Optional<Agent> findByBuiltinKey(String builtinKey);
}
