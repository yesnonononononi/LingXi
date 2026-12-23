package com.summit.lx.workflow.infrastructure.tools.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.workflow.infrastructure.tools.arguments.PlanCreateArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.PlanDecisionItem;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** {@link CreatePlanTool#normalize} 的参数校验与待拍板项 id 归一化定向单测。 */
class CreatePlanToolTest {

    private final ToolCallConverter converter = new ToolCallConverter(new ObjectMapper());

    @Test
    void normalizesMissingDuplicateAndInvalidDecisionIdsWithoutCollidingWithValidIds() {
        PlanCreateArgument arg = new PlanCreateArgument();
        arg.setTitle("  方案标题  ");
        arg.setSummary("   ");
        arg.setText("## 内容");
        arg.setDecisions(List.of(
                item(null, " 第一题？ ", Arrays.asList(" A ", " ", null, "B")),
                item("d1", "第二题？", List.of("C")),
                item("d1", "重复 id 题？", List.of("D")),
                item("bad id", "含空白 id 题？", List.of("E")),
                item("a-b", "含连字符 id 题？", List.of("F")),
                item("customKey", "合法自定义 id 题？", List.of())));

        ToolCallConverter.PlanContent normalized = CreatePlanTool.normalize(arg);

        assertEquals("方案标题", normalized.title());
        assertNull(normalized.summary(), "空白摘要应归一为 null");
        assertEquals("## 内容", normalized.text());
        assertEquals(List.of("d2", "d1", "d3", "d4", "d5", "customKey"),
                normalized.decisions().stream().map(ToolCallConverter.PlanDecision::id).toList());
        assertEquals("第一题？", normalized.decisions().getFirst().question());
        assertEquals(List.of("A", "B"), normalized.decisions().getFirst().options());

        // 写读同源往返
        String json = converter.planContent(normalized);
        assertEquals(normalized.decisions(), converter.readPlanDecisions(json));
        assertFalse(json.contains("\"summary\""), "空摘要不应写出键");
    }

    @Test
    void rejectsInvalidTitleTextAndOversizedDecisions() {
        PlanCreateArgument blankTitle = new PlanCreateArgument();
        blankTitle.setTitle("  ");
        blankTitle.setText("正文");
        assertThrows(ToolArgumentException.class, () -> CreatePlanTool.normalize(blankTitle));

        PlanCreateArgument blankText = new PlanCreateArgument();
        blankText.setTitle("标题");
        blankText.setText("   ");
        assertThrows(ToolArgumentException.class, () -> CreatePlanTool.normalize(blankText));

        PlanCreateArgument tooMany = new PlanCreateArgument();
        tooMany.setTitle("标题");
        tooMany.setText("正文");
        List<PlanDecisionItem> eleven = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            eleven.add(item("q" + i, "问题 " + i, List.of("是")));
        }
        tooMany.setDecisions(eleven);
        assertThrows(ToolArgumentException.class, () -> CreatePlanTool.normalize(tooMany));

        PlanCreateArgument emptyQuestion = new PlanCreateArgument();
        emptyQuestion.setTitle("标题");
        emptyQuestion.setText("正文");
        emptyQuestion.setDecisions(List.of(item("d1", "  ", List.of("是"))));
        assertThrows(ToolArgumentException.class, () -> CreatePlanTool.normalize(emptyQuestion));
    }

    private static PlanDecisionItem item(String id, String question, List<String> options) {
        PlanDecisionItem item = new PlanDecisionItem();
        item.setId(id);
        item.setQuestion(question);
        item.setOptions(options);
        return item;
    }
}
