package com.summit.dp.workflow.application.filerecord;

/**
 * 单次执行内的文件改动轻量摘要：不做基线重放、不重算增删行数，仅汇总记录频次与状态标记。
 *
 * @param filePath   文件绝对路径
 * @param edits      该文件在本次执行中的记录条数
 * @param created    首条记录无基线且未丢失基线时视为本次执行新建
 * @param rolledBack 末条记录是否已标记回滚
 * @param deleted    磁盘探测结果：该路径此刻已不存在常规文件
 */
public record ExecutionFileChange(
        String filePath,
        int edits,
        boolean created,
        boolean rolledBack,
        boolean deleted
) {
}
