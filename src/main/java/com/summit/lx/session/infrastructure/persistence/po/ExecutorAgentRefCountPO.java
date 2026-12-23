package com.summit.lx.session.infrastructure.persistence.po;

import lombok.Data;

/**
 * 「会话以某个智能体为执行体」的引用计数投影（非表映射）。
 *
 * <p>一次分组查询覆盖整批智能体：删除前的引用校验只需这一份映射，按智能体逐个查会在
 * 批量删除上退化成 N 次往返。没有会话引用的智能体不会出现在结果里，调用方按下标取 0。</p>
 */
@Data
public class ExecutorAgentRefCountPO {

    /** 执行体智能体 id。 */
    private Long executorAgentId;
    /** 以它为执行体的会话行数。 */
    private Long sessionCount;
}
