package com.summit.lx.checklist.application;

import com.summit.lx.checklist.domain.model.ChecklistRules;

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
            return "The execution checklist still has unresolved steps; mark outcomes accurately with update_checklist_step first.";
        }
        StringBuilder text = new StringBuilder();
        text.append("You indicated completion this turn, but the execution checklist \"").append(snapshot.getTitle())
                .append("\" still has pending steps:\n");
        int listed = 0;
        for (ChecklistVO.StepVO step : decision.pendingSteps()) {
            if (listed >= ChecklistRules.MAX_REMIND_STEPS) {
                text.append("- ").append(decision.pendingSteps().size() - listed)
                        .append(" additional step(s) omitted; check the checklist snapshot\n");
                break;
            }
            text.append("- #").append(step.getSeq())
                    .append(" | stepId ").append(step.getStepId())
                    .append(" | ").append(preview(step.getContent(), CONTENT_PREVIEW))
                    .append('\n');
            listed++;
        }
        text.append("Handle each item honestly: mark COMPLETED with update_checklist_step if actually done, FAILED if it failed, or SKIPPED if intentionally skipped.\n")
                .append("Do not mark unfinished work as COMPLETED just to clear the checklist; use modify_checklist to edit, add, or remove steps.\n")
                .append("Reference: checklistId=").append(snapshot.getChecklistId())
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
        text.append("Execution checklist updated: \"").append(snapshot.getTitle())
                .append("\" (checklistId=").append(snapshot.getChecklistId())
                .append(", progressVersion=").append(snapshot.getProgressVersion())
                .append("), ").append(unresolved).append(" step(s) still unresolved.");
        appendFocus(text, focus);
        text.append("\nWhen progressing, you may call update_checklist_step in parallel in the same turn as your next batch of tool calls");
        if (focus.canContinueNextStep()) {
            text.append(" (pass continueNextStep=true when completing the current step)");
        }
        text.append("; call get_current_checklist only if you need the full checklist body.\n")
                .append("This checklist is not an approval plan and does not create an approval card.");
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
        text.append("Execution checklist \"").append(snapshot.getTitle())
                .append("\" (checklistId=").append(snapshot.getChecklistId())
                .append(", progressVersion=").append(snapshot.getProgressVersion())
                .append(") has not been updated for ").append(idleRounds)
                .append(" consecutive turns, with ").append(unresolved).append(" step(s) still unresolved.");
        appendFocus(text, focus);
        text.append("\nIf you finished a step or switched work, call update_checklist_step in parallel in the same turn as your next batch of tool calls");
        if (focus.canContinueNextStep()) {
            text.append(" (pass continueNextStep=true when finishing the current step)");
        }
        text.append("; if you are still on the current step, keep working without falsely reporting completion.");
        return text.toString();
    }

    /** 渲染清单上下文注入：让新执行与压缩后的模型拿到清单标识与稳定 stepId。 */
    public static String renderContext(ChecklistVO snapshot) {
        StringBuilder text = new StringBuilder();
        text.append("This session has an active execution checklist \"").append(snapshot.getTitle())
                .append("\" (checklistId=").append(snapshot.getChecklistId())
                .append(", progressVersion=").append(snapshot.getProgressVersion()).append("):\n");
        for (ChecklistVO.StepVO step : snapshot.sortedSteps()) {
            text.append("- #").append(step.getSeq())
                    .append(" | stepId ").append(step.getStepId())
                    .append(" | ").append(step.getStatus())
                    .append(" | ").append(step.getContent())
                    .append('\n');
        }
        text.append("Mark a step IN_PROGRESS with update_checklist_step before starting it, and mark its actual outcome immediately upon finishing; this checklist is not an approval plan and does not create an approval card.");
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
            text.append("\nCurrently in progress: stepId ").append(focus.primaryInProgress().getStepId())
                    .append(" | ").append(preview(focus.primaryInProgress().getContent(), FOCUS_PREVIEW));
            if (focus.extraInProgress() > 0) {
                text.append(" (").append(focus.extraInProgress()).append(" more in-progress step(s))");
            }
        }
        if (focus.nextPending() != null) {
            text.append("\nNext pending: stepId ").append(focus.nextPending().getStepId())
                    .append(" | ").append(preview(focus.nextPending().getContent(), FOCUS_PREVIEW));
        } else if (focus.earlierPending() != null) {
            text.append("\nRemaining pending: stepId ").append(focus.earlierPending().getStepId())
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
