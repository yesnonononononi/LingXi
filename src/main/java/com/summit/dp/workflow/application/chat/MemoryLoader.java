package com.summit.dp.workflow.application.chat;

import com.summit.core.conversation.message.ContextSectionKind;
import com.summit.core.conversation.message.Message;
import com.summit.core.workspace.WorkspaceSpec;
import com.summit.runtime.conversation.ContextDynamicAssembler;

import java.util.List;

/**
 * 记忆正文来源：返回值按顺序并入 {@code ContextSpec.memory}，由框架渲染进每轮的动态上下文块。
 *
 * <p>不进系统提示词：那块内容必须字节恒定才能命中断言缓存，记忆每轮都变，塞进去等于每轮全量重算。</p>
 *
 * <p>返回空列表表示「本轮不参与」；未绑定工作区、文件缺失都走这条 —— 记忆是可选增强，
 * 读不到不能把一次请求受理变成失败。</p>
 */
@FunctionalInterface
public interface MemoryLoader {
    List<String> load(WorkspaceSpec workspace);

    /**
     * 按注册顺序汇总所有来源。
     *
     * <p>根会话与子 Agent 必须走同一个入口：两边各写一遍 flatMap，迟早一边改了另一边没改，
     * 「统一口径」就成了口头约定。</p>
     */
    static List<String> collect(List<MemoryLoader> loaders, WorkspaceSpec workspace) {
        return loaders.stream().flatMap(loader -> loader.load(workspace).stream()).toList();
    }

    /**
     * 解析本轮请求的 {@code ContextSpec.memory}：会话历史中已有动态记忆块时原样沿用，
     * 仅在首轮或上下文压缩重建后才重新从磁盘加载最新记忆。
     *
     * <p>框架 {@code ContextChangeDiscover} 按整块 {@code MEMORY} 字符串做逐字 diff：
     * 只要 wiki 目录或用户记忆每轮微调，都会触发整段记忆（含 {@code AGENTS.md}、用户记忆、wiki 目录）
     * 被当成新块重复追加进上下文。会话内冻结即可在零框架改动下避免重复堆叠，
     * 同会话内的最新知识变更仍可通过 {@code search_wiki}/{@code load_memory} 实时读取。</p>
     */
    static List<String> resolve(List<MemoryLoader> loaders, WorkspaceSpec workspace, List<Message> history) {
        if (history != null && !history.isEmpty()) {
            String existing = ContextDynamicAssembler.latestSections(history, history.size())
                    .get(ContextSectionKind.MEMORY);
            if (existing != null && !existing.isBlank() && !ContextDynamicAssembler.CLEARED_BODY.equals(existing)) {
                return List.of(existing);
            }
        }
        return collect(loaders, workspace);
    }
}
