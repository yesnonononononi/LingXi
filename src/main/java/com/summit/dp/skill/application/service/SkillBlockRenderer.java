package com.summit.dp.skill.application.service;

import com.summit.dp.skill.application.vo.SkillDetailVO;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 技能正文块渲染：把一条技能渲染成模型可直接执行的文本。
 *
 * <p>字段与 {@code read_skill} 的输出同构（name / path / resourceDirectory / content）：
 * 框架的技能提示词里写着「全文已在会话里就别再 read_skill」，同构让模型两处读到同一套字段；
 * 资源目录一并给出来，技能内引用的脚本与模板按它解析。</p>
 *
 * <p><b>两处共用这一份渲染</b>：用户本轮选定的技能（进用户消息）与智能体预置的技能（进
 * {@code SKILL_BODY} 动态段）。分开写两份，早晚会漂成两种字段名，而模型只认读过的那一种。</p>
 */
@Component
public class SkillBlockRenderer {

    /** 用户本轮显式选定的技能：块头标明来源。 */
    public String renderSelected(SkillDetailVO skill) {
        return render(skill, "[技能: " + skill.name() + "]");
    }

    /** 智能体预置的技能：块头与前者区分，让模型知道这条技能不是用户点的。 */
    public String renderPreloaded(SkillDetailVO skill) {
        return render(skill, "[预置技能: " + skill.name() + "]");
    }

    /** 技能块头 + 与 {@code read_skill} 同构的四行字段。 */
    private static String render(SkillDetailVO skill, String heading) {
        StringBuilder block = new StringBuilder(heading).append('\n');
        block.append("name: ").append(skill.name()).append('\n');
        block.append("path: ").append(skill.path()).append('\n');
        block.append("resourceDirectory: ").append(resourceDirectory(skill.path())).append('\n');
        block.append("content:\n").append(skill.content());
        return block.toString();
    }

    /** 资源目录是 SKILL.md 所在目录：技能内部引用按它相对解析。 */
    private static String resourceDirectory(String skillPath) {
        Path parent = Path.of(skillPath).getParent();
        return parent == null ? skillPath : parent.toString();
    }
}
