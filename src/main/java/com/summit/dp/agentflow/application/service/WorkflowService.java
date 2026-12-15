package com.summit.dp.agentflow.application.service;

import com.summit.dp.agentflow.application.command.WorkflowCommand;
import com.summit.dp.agentflow.application.vo.WorkflowVO;

import java.util.List;

/**
 * 工作流模板应用服务：模板的唯一写入口。
 *
 * <p>业务失败一律抛 {@code ClientException}（中文文案直接回给调用方）；事务边界在这里。</p>
 */
public interface WorkflowService {

    /** 全部模板，最近改动的在前。 */
    List<WorkflowVO> list();

    /** 读一份模板（含节点图）。 */
    WorkflowVO findById(long id);

    /** 新建模板；节点里没给标识的由服务端分配。 */
    WorkflowVO create(WorkflowCommand command);

    /** 整份替换模板内容，模板版本递增。 */
    WorkflowVO update(long id, WorkflowCommand command);

    /** 删除模板；已启动的运行实例各自持有冻结副本，不受影响。 */
    void delete(long id);
}
