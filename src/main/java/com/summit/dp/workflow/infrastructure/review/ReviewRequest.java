package com.summit.dp.workflow.infrastructure.review;

/**
 * 只读审查的输入：准则 + 节点的自定义验收标准 + 要判的正文 + 客观工具事实。
 *
 * @param criteria              验收准则（工作流节点为标题、任务与本次运行的需求）
 * @param acceptanceCriteria    节点自定义验收标准：用户为这个节点设的达标条件，未填为 null
 * @param branchHint            成功/失败分支的参照描述，帮裁判对齐路由语义；可为空
 * @param previousFailureReason 回环重试时上一轮未通过的原因，帮裁判重点复核旧缺口是否已解决；首轮或无回环为 null
 * @param actualOutput          执行体本轮文本输出
 * @param evidenceSummary       客观工具事实摘要（改过哪些文件、跑过什么命令与退出码）
 * @param fallbackModelId       节点自身使用的模型，旁路模型未配置时回落用
 */
public record ReviewRequest(String criteria, String acceptanceCriteria, String branchHint,
                            String previousFailureReason, String actualOutput,
                            String evidenceSummary, Long fallbackModelId) {
}
