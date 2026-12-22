package com.summit.dp.workflow.application.chat.schema.formatter;

import com.summit.dp.session.domain.model.SkillSchema;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.skill.application.service.SkillQueryService;
import com.summit.dp.skill.application.vo.SkillDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * 技能选择的格式化策略：把用户选定的技能解析成模型可直接执行的正文块。
 *
 * <p>字段与 {@code read_skill} 的输出同构（name / path / resourceDirectory / content）：
 * 框架的技能提示词里写着「全文已在会话里就别再 read_skill」，同构让模型两处读到同一套字段；
 * 资源目录一并给出来，技能内引用的脚本与模板按它解析。</p>
 *
 * <p>正文每次发送现读技能目录，不存快照：技能是文件，改了正文下一轮就生效。预算由
 * {@link FormatContext#remainingChars()} 给定，超出直接拒绝并指名技能 —— 与文档附件同一个口径，
 * 截断只会把半截执行说明塞给模型。</p>
 */
@Component
@RequiredArgsConstructor
public class SkillFormatterStrategy implements InputSchemaFormatterStrategy<SkillSchema> {

    private final SkillQueryService skillQueryService;

    @Override
    public Class<SkillSchema> schemaType() {
        return SkillSchema.class;
    }

    @Override
    public FormattedSchemaSegment format(SkillSchema schema, FormatContext ctx) {
        SkillDetailVO skill = skillQueryService.skillDetail(schema.name());
        String block = renderBlock(skill);
        if (block.codePointCount(0, block.length()) > ctx.remainingChars()) {
            throw new ClientException("技能「" + skill.name() + "」正文超过本轮剩余输入额度 "
                    + ctx.remainingChars() + " 个字符，请精简前文或换用更小的技能");
        }
        return new FormattedSchemaSegment(block, List.of(), schema);
    }

    /** 块头注明这是本轮选定的技能，字段名与 {@code read_skill} 对齐。 */
    private static String renderBlock(SkillDetailVO skill) {
        StringBuilder block = new StringBuilder("[技能: ").append(skill.name()).append("]\n");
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
