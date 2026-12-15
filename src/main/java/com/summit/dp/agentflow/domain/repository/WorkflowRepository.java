package com.summit.dp.agentflow.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.agentflow.domain.model.Workflow;

import java.util.List;

/** 工作流模板仓储：整份聚合读写，节点随模板一起落盘。 */
public interface WorkflowRepository extends RepositoryTemplate<Workflow, Long> {

    /** 全部模板，最近改动的在前。 */
    List<Workflow> findAll();

    /** 按标识删除；不存在时什么也不做。 */
    void deleteById(long id);
}
