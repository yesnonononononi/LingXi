package com.summit.lx.workflow.application.chat.schema.formatter;

import com.summit.lx.session.domain.model.SkillSchema;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.skill.application.service.SkillBlockRenderer;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillDetailVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 技能选择的格式化策略：把用户选定的技能解析成模型可直接执行的正文块。
 *
 * <p>块本身由 {@link SkillBlockRenderer} 渲染：智能体预置技能走同一份渲染，两处字段一旦各写各的，
 * 模型就会对同一个技能读到两套字段名。</p>
 *
 * <p>正文每次发送现读技能目录，不存快照：技能是文件，改了正文下一轮就生效。预算由
 * {@link FormatContext#remainingChars()} 给定，超出直接拒绝并指名技能 —— 与文档附件同一个口径，
 * 截断只会把半截执行说明塞给模型。</p>
 */
@Component
@RequiredArgsConstructor
public class SkillFormatterStrategy implements InputSchemaFormatterStrategy<SkillSchema> {

    private final SkillQueryService skillQueryService;
    private final SkillBlockRenderer blockRenderer;

    @Override
    public Class<SkillSchema> schemaType() {
        return SkillSchema.class;
    }

    @Override
    public FormattedSchemaSegment format(SkillSchema schema, FormatContext ctx) {
        SkillDetailVO skill = skillQueryService.skillDetail(schema.name());
        String block = blockRenderer.renderSelected(skill);
        if (block.codePointCount(0, block.length()) > ctx.remainingChars()) {
            throw new ClientException("技能「" + skill.name() + "」正文超过本轮剩余输入额度 "
                    + ctx.remainingChars() + " 个字符，请精简前文或换用更小的技能");
        }
        return new FormattedSchemaSegment(block, List.of(), schema);
    }
}
