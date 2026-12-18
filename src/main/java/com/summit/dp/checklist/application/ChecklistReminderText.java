package com.summit.dp.checklist.application;

import com.summit.dp.checklist.domain.model.ChecklistRules;

/**
 * 提醒文案渲染。
 *
 * <p>为什么单独成类：文案要带上稳定 stepId（模型必须用 ID 指对步骤）、
 * 要列出序号与内容，还要受条数上限约束。把它塞进拦截器会让一个只该做决策翻译的类
 * 变成文案工坊，也就没法单独验证「大清单不会撑爆上下文」。</p>
 */
public final class ChecklistReminderText {

    /** 单条内容的展示上限：内容本身最多 500 字，提醒里只保留开头，避免一行挤占整段上下文。 */
    private static final int CONTENT_PREVIEW = 120;

    /** 焦点步骤的摘要上限：够模型一眼认出当前步即可，避免在每条通知里重复计费。 */
    private static final int FOCUS_PREVIEW = 40;

    private ChecklistReminderText() {
    }

    /** 渲染「你还有没做完的步骤」提醒。 */
    public static String render(ReminderDecision decision) {
        ChecklistVO snapshot = decision.checklist();
        if (snapshot == null) {
            return "执行清单仍有未处理的步骤，请先用 update_checklist_step 如实标记结果。";
        }
        StringBuilder text = new StringBuilder();
        text.append("你在这一轮表示已完成，但本次任务的执行清单「").append(snapshot.getTitle())
                .append("」仍有待处理步骤：\n");
        int listed = 0;
        for (ChecklistVO.StepVO step : decision.pendingSteps()) {
            if (listed >= ChecklistRules.MAX_REMIND_STEPS) {
                text.append("- 另有 ").append(decision.pendingSteps().size() - listed)
                        .append(" 个步骤未逐条列出，请用清单快照核对\n");
                break;
            }
            text.append("- 序号 ").append(step.getSeq())
                    .append(" | stepId ").append(step.getStepId())
                    .append(" | ").append(preview(step.getContent(), CONTENT_PREVIEW))
                    .append('\n');
            listed++;
        }
        text.append("请逐项如实处理：真的做完用 update_checklist_step 标记 COMPLETED，失败标 FAILED，决定不做标 SKIPPED。\n")
                .append("不要为了清空清单把没有完成的工作标成成功；需要改步骤内容或增删步骤请用 modify_checklist。\n")
                .append("关联标识：checklistId=").append(snapshot.getChecklistId())
                .append(", progressVersion=").append(snapshot.getProgressVersion());
        return text.toString();
    }

    /**
     * 渲染「清单已更新」通知。
     *
     * <p>不塞全量正文，只带标识、版本、未结束步骤数以及当前焦点步骤的 {@code stepId} 与短摘要：
     * 让模型无需先调 {@code get_current_checklist} 就能顺手推进，同时避免重复计费。</p>
     */
    public static String renderUpdate(ChecklistVO snapshot) {
        long unresolved = countUnresolved(snapshot);
        FocusSteps focus = resolveFocus(snapshot, unresolved);
        StringBuilder text = new StringBuilder();
        text.append("执行清单已更新：「").append(snapshot.getTitle())
                .append("」（checklistId=").append(snapshot.getChecklistId())
                .append("，进度版本=").append(snapshot.getProgressVersion())
                .append("），仍有 ").append(unresolved).append(" 个步骤未结束。");
        appendFocus(text, focus);
        text.append("\n推进时可在下一批业务工具调用的同一轮并行调用 update_checklist_step");
        if (focus.canContinueNextStep()) {
            text.append("（完成当前步时可传 continueNextStep=true）");
        }
        text.append("；需要完整清单正文时再调用 get_current_checklist。\n")
                .append("这份清单不是审批计划，不产生审批卡片。");
        return text.toString();
    }

    /**
     * 渲染「静默多轮未更新」的轻量近因提醒。
     *
     * <p>带上当前焦点步骤的稳定 {@code stepId}，并提示可与下一批业务工具同轮并行更新，
     * 避免为了汇报进度额外浪费模型轮次。</p>
     */
    public static String renderStaleNudge(ChecklistVO snapshot, int idleRounds) {
        long unresolved = countUnresolved(snapshot);
        FocusSteps focus = resolveFocus(snapshot, unresolved);
        StringBuilder text = new StringBuilder();
        text.append("执行清单「").append(snapshot.getTitle())
                .append("」（checklistId=").append(snapshot.getChecklistId())
                .append("，进度版本=").append(snapshot.getProgressVersion())
                .append("）已连续 ").append(idleRounds)
                .append(" 轮未更新，仍有 ").append(unresolved).append(" 个步骤未结束。");
        appendFocus(text, focus);
        text.append("\n如已完成某步或切换了工作，请在发起下一批业务工具调用的同一轮并行调用 update_checklist_step");
        if (focus.canContinueNextStep()) {
            text.append("（结束当前步时可传 continueNextStep=true）");
        }
        text.append("；若确实仍在当前步则继续执行，勿虚报完成。");
        return text.toString();
    }

    /** 渲染清单上下文注入：让新执行与压缩后的模型拿到清单标识与稳定 stepId。 */
    public static String renderContext(ChecklistVO snapshot) {
        StringBuilder text = new StringBuilder();
        text.append("本次会话已有执行清单「").append(snapshot.getTitle())
                .append("」（checklistId=").append(snapshot.getChecklistId())
                .append("，进度版本=").append(snapshot.getProgressVersion()).append("）：\n");
        for (ChecklistVO.StepVO step : snapshot.sortedSteps()) {
            text.append("- 序号 ").append(step.getSeq())
                    .append(" | stepId ").append(step.getStepId())
                    .append(" | ").append(step.getStatus())
                    .append(" | ").append(step.getContent())
                    .append('\n');
        }
        text.append("开始处理步骤前用 update_checklist_step 标记 IN_PROGRESS，完成后立刻如实标记结果；这份清单不是审批计划，不产生审批卡片。");
        return text.toString();
    }

    public static long countUnresolved(ChecklistVO snapshot) {
        return snapshot.sortedSteps().stream()
                .filter(step -> "PENDING".equals(step.getStatus()) || "IN_PROGRESS".equals(step.getStatus()))
                .count();
    }

    /**
     * 解析焦点步骤，与领域层 {@code continueNextStep=true} 的顺序推进语义保持一致：
     * 存在进行中步骤时，优先指向其之后的第一个待处理步骤；仅当其后已无待处理步骤时，才回退提示更早的待处理步骤。
     */
    private static FocusSteps resolveFocus(ChecklistVO snapshot, long unresolved) {
        ChecklistVO.StepVO primaryInProgress = null;
        int extraInProgress = 0;
        ChecklistVO.StepVO earlierPending = null;
        ChecklistVO.StepVO followingPending = null;
        for (ChecklistVO.StepVO step : snapshot.sortedSteps()) {
            String status = step.getStatus();
            if ("IN_PROGRESS".equals(status)) {
                if (primaryInProgress == null) {
                    primaryInProgress = step;
                } else {
                    extraInProgress++;
                }
            } else if ("PENDING".equals(status)) {
                if (primaryInProgress == null) {
                    if (earlierPending == null) {
                        earlierPending = step;
                    }
                } else if (followingPending == null) {
                    followingPending = step;
                }
            }
        }
        if (primaryInProgress == null) {
            return new FocusSteps(null, 0, earlierPending, null, unresolved > 1);
        }
        return new FocusSteps(primaryInProgress, extraInProgress, followingPending,
                followingPending == null ? earlierPending : null, followingPending != null);
    }

    private static void appendFocus(StringBuilder text, FocusSteps focus) {
        if (focus.primaryInProgress() != null) {
            text.append("\n当前进行中：stepId ").append(focus.primaryInProgress().getStepId())
                    .append(" | ").append(preview(focus.primaryInProgress().getContent(), FOCUS_PREVIEW));
            if (focus.extraInProgress() > 0) {
                text.append("（另有 ").append(focus.extraInProgress()).append(" 个进行中步骤）");
            }
        }
        if (focus.nextPending() != null) {
            text.append("\n下一待处理：stepId ").append(focus.nextPending().getStepId())
                    .append(" | ").append(preview(focus.nextPending().getContent(), FOCUS_PREVIEW));
        } else if (focus.earlierPending() != null) {
            text.append("\n其余待处理：stepId ").append(focus.earlierPending().getStepId())
                    .append(" | ").append(preview(focus.earlierPending().getContent(), FOCUS_PREVIEW));
        }
    }

    private static String preview(String content, int limit) {
        if (content == null || content.isBlank()) {
            return "";
        }
        String singleLine = content.trim().replaceAll("\\s+", " ");
        if (singleLine.length() <= limit) {
            return singleLine;
        }
        int cut = limit;
        if (cut > 0 && Character.isHighSurrogate(singleLine.charAt(cut - 1))) {
            cut--;
        }
        return singleLine.substring(0, cut) + "…";
    }

    private record FocusSteps(
            ChecklistVO.StepVO primaryInProgress,
            int extraInProgress,
            ChecklistVO.StepVO nextPending,
            ChecklistVO.StepVO earlierPending,
            boolean canContinueNextStep) {
    }
}
