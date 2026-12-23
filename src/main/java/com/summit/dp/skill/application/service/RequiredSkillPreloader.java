package com.summit.dp.skill.application.service;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.skill.application.vo.SkillDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 智能体预置技能：把 {@code Agent.requireSkills} 里的技能名解析成本轮要预喂给模型的正文块。
 *
 * <p><b>缺一即报错，不静默跳过</b>：预置技能是用户为这个智能体明确配置的条件，跳过一篇等于
 * 让它在缺少必需流程说明的情况下开工，而用户从界面上看不出少了什么。报错文案点名智能体与技能，
 * 并给出恢复路径（改配置或把 {@code SKILL.md} 放回技能目录）—— 技能是纯文件，缺一个文件
 * 不该让该智能体的对话永久打不开。</p>
 *
 * <p><b>同一轮用户已选的技能不重复喂</b>：那份正文已经随用户消息进上下文（技能名是唯一键，
 * 同名即同一条），再发一遍只是把同一段执行说明买两次。</p>
 */
@Service
@RequiredArgsConstructor
public class RequiredSkillPreloader {

    private static final String ENABLE_HINT = "请到 设置 → 智能体 → 技能 配置技能目录后重试";
    private static final String RESTORE_HINT = "请到 设置 → 智能体 编辑该智能体的预置技能，或把该技能的 SKILL.md 放回技能目录";

    private final SkillQueryService skillQueryService;
    private final SkillBlockRenderer blockRenderer;

    /**
     * 解析并渲染预置技能块。
     *
     * @param agentName        智能体展示名，报错文案里点名用（用户才知道去哪改）
     * @param requiredSkills   智能体配置的预置技能名；空表示不预喂
     * @param alreadySelected  本轮用户已选的技能名（正文已在用户消息里）
     * @return 按配置顺序排列的正文块；全部已选时为空列表
     */
    public List<String> preload(String agentName, List<String> requiredSkills, Collection<String> alreadySelected) {
        if (requiredSkills == null || requiredSkills.isEmpty()) {
            return List.of();
        }
        if (!skillQueryService.enabled()) {
            throw new ClientException("智能体「" + agentName + "」的预置技能无法加载：当前未启用技能目录，" + ENABLE_HINT);
        }
        List<String> blocks = new ArrayList<>(requiredSkills.size());
        for (String name : requiredSkills) {
            if (alreadySelected != null && alreadySelected.contains(name)) {
                continue;
            }
            SkillDetailVO skill = resolve(agentName, name);
            blocks.add(blockRenderer.renderPreloaded(skill));
        }
        return blocks;
    }

    private SkillDetailVO resolve(String agentName, String name) {
        try {
            return skillQueryService.skillDetail(name);
        } catch (ClientException missing) {
            throw new ClientException("智能体「" + agentName + "」的预置技能「" + name + "」不可用："
                    + missing.getMessage() + "。" + RESTORE_HINT);
        }
    }
}
