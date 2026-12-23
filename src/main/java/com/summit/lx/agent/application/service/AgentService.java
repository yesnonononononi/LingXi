package com.summit.lx.agent.application.service;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.command.AgentBatchDeleteCommand;
import com.summit.lx.agent.application.command.AgentBatchModelCommand;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.vo.AgentVO;

import java.util.Collection;
import java.util.List;

/** Agent 应用层服务接口（生成骨架） */
public interface AgentService {
    Result<AgentVO> findById(Long id);

    Result<PageResult<AgentVO>> findPage(Integer page, Integer pageSize);

    /** 新增智能体，回传新建记录：调用方靠它定位刚建的那一条，不按名字反查。 */
    Result<AgentVO> add(AgentCommand command);

    Result<Void> update(AgentCommand command);

    /** 批量把多个智能体的基座模型改成同一个，返回实际更新条数。 */
    Result<Integer> changeModelBatch(AgentBatchModelCommand command);

    /** 批量删除智能体：任一勾选项不可删就整体拒绝，返回实际删除条数。 */
    Result<Integer> batchDel(AgentBatchDeleteCommand command);

    Result<Void> delById(Long id);

    Result<List<AgentVO>> queryIn(Collection<Long> ids);

    /** 可被委派的通用子代理池（{@code delegatable = true}）；非团队会话的目标目录只取它。 */
    Result<List<AgentVO>> listDelegatable();

    /**
     * 内置默认智能体：会话未指定执行体时由它执行。
     *
     * <p>它由启动期种子随包播种，是「未指定 Agent」唯一的落点；缺失只有播种失败一种可能，
     * 因此直接报错，不回落任何虚构的路径。</p>
     */
    AgentVO defaultAgent();
}
