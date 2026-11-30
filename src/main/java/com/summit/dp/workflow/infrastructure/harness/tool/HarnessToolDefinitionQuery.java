package com.summit.dp.workflow.infrastructure.harness.tool;

import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.core.tool.ToolRegistry;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.tools.application.port.ToolDefinitionQuery;
import com.summit.dp.tools.application.vo.ToolCategory;
import com.summit.dp.tools.application.vo.ToolVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 协作工具只由工作流显式授予，不能出现在普通配置目录。 */
@Component
@RequiredArgsConstructor
public class HarnessToolDefinitionQuery implements ToolDefinitionQuery {
    /** 分组序即枚举声明序，组内按机器名排：前端拿到即可直接分段渲染，不再二次排序。 */
    private static final Comparator<ToolVO> BY_CATEGORY_THEN_NAME =
            Comparator.comparingInt((ToolVO tool) -> tool.category().ordinal()).thenComparing(ToolVO::name);

    private final ToolRegistry toolRegistry;
    private final ToolCatalog toolCatalog;

    @Override
    public List<ToolVO> list() {
        List<ToolVO> result = new ArrayList<>();
        if (toolRegistry != null && toolRegistry.getTools() != null) {
            for (ToolDefinition<? extends ToolExecutor> definition : toolRegistry.getTools().values()) {
                if (toolCatalog != null && toolCatalog.isCommanderTool(definition.name())) continue;
                result.add(new ToolVO(definition.name(), definition.description(), definition.readOnly(),
                        toolCatalog == null ? ToolCategory.OTHER : toolCatalog.categoryOf(definition.name())));
            }
        }
        result.sort(BY_CATEGORY_THEN_NAME);
        return result;
    }
}
