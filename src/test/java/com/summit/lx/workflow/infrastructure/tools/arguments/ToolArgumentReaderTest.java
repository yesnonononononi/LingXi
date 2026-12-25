package com.summit.lx.workflow.infrastructure.tools.arguments;

import com.summit.lx.workflow.infrastructure.tools.terminal.backend.ManageCommandToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具参数是模型生成的，键名不可控：
 * 正式键要能解析；关闭了根对象的工具不再兜同义键，其余工具的别名仍兜；真错要给一句能自愈的中文。
 */
class ToolArgumentReaderTest {

    @Test
    void ignoresUnknownKeysAndBindsSynonymKeys() {
        ExecuteCommandRequest named = ToolArgumentReader.read(
                "{\"command\":\"git status\",\"description\":\"看工作树是否干净\",\"shell\":\"cmd\"}",
                ExecuteCommandRequest.class);
        assertEquals("看工作树是否干净", named.getDescription());

        for (String key : new String[]{"intention", "intent", "purpose", "summary"}) {
            ExecuteCommandRequest aliased = ToolArgumentReader.read(
                    "{\"command\":\"git status\",\"" + key + "\":\"看工作树\",\"timeout\":30}", ExecuteCommandRequest.class);
            assertEquals("看工作树", aliased.getDescription(), key);
            assertEquals("git status", aliased.getCommand(), key);
        }
    }

    /** 真解析不了时，回执要点名可用参数，且不带类全名，让模型下一轮能自己改对。 */
    @Test
    void reportsDeclaredArgumentKeysWhenArgumentsCannotBeParsed() {
        ToolArgumentException wrongType = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("{\"command\":{\"nested\":1}}", ExecuteCommandRequest.class));
        assertTrue(wrongType.getMessage().startsWith("Tool arguments do not match the schema"), wrongType.getMessage());
        assertTrue(wrongType.getMessage().contains("description"), wrongType.getMessage());
        assertEquals(wrongType.getMessage(), wrongType.toString());

        ToolArgumentException brokenJson = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("{\"command\":", ExecuteCommandRequest.class));
        assertTrue(brokenJson.getMessage().startsWith("Tool arguments are not valid JSON"), brokenJson.getMessage());

        ToolArgumentException blank = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("  ", ExecuteCommandRequest.class));
        assertTrue(blank.getMessage().startsWith("Tool arguments cannot be empty"), blank.getMessage());

        ToolArgumentException editBlank = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("  ", EditFileRequest.class));
        assertTrue(editBlank.getMessage().contains("edits"), editBlank.getMessage());
        assertFalse(editBlank.getMessage().contains("new_text"), editBlank.getMessage());
    }

    /** 没关闭根对象的工具保留同义键兜底：它们的输入面本来就是开放的。 */
    @Test
    void bindsSnakeCaseAliasesOnToolsThatKeepTheirObjectOpen() {
        EditFileRequest editFile = ToolArgumentReader.read(
                "{\"path\":\"a.txt\",\"edits\":[{\"type\":\"REPLACE\",\"old_text\":\"old\",\"new_text\":\"new\"}]}",
                EditFileRequest.class);
        assertEquals("old", editFile.getEdits().getFirst().oldText());
        assertEquals("new", editFile.getEdits().getFirst().newText());

        EditWikiArgument editWiki = ToolArgumentReader.read(
                "{\"wiki_name\":\"m.md\",\"edits\":[{\"type\":\"INSERT_AFTER\",\"anchor\":\"h\",\"old_text\":\"o\",\"new_text\":\"n\"}]}",
                EditWikiArgument.class);
        assertEquals("m.md", editWiki.getWikiName());
        assertEquals("o", editWiki.getEdits().getFirst().oldText());
        assertEquals("n", editWiki.getEdits().getFirst().newText());

        ReadFileRequest readFile = ToolArgumentReader.read(
                "{\"path\":\"a.txt\",\"start_line\":10,\"end_line\":20}",
                ReadFileRequest.class);
        assertEquals(10, readFile.getStartLine());
        assertEquals(20, readFile.getEndLine());

        ReadDocumentRequest readDoc = ToolArgumentReader.read(
                "{\"attachment_id\":\"att-1\",\"start_page\":2,\"end_page\":5,\"start_line\":12,\"sheet\":\"汇总\",\"mode\":\"text\"}",
                ReadDocumentRequest.class);
        assertEquals("att-1", readDoc.getAttachmentId());
        assertEquals(2, readDoc.getStartPage());
        assertEquals(5, readDoc.getEndPage());
        assertEquals(12, readDoc.getStartLine());
        assertEquals("汇总", readDoc.getSheet());

        SearchFilesRequest search = ToolArgumentReader.read(
                "{\"pattern\":\"foo\",\"ignore_case\":true,\"max_results\":50}",
                SearchFilesRequest.class);
        assertEquals(Boolean.TRUE, search.getIgnoreCase());
        assertEquals(50, search.getMaxResults());

        ManageCommandToolExecutor.Request manage = ToolArgumentReader.read(
                "{\"action\":\"read\",\"task_id\":42}",
                ManageCommandToolExecutor.Request.class);
        assertEquals("read", manage.action());
        assertEquals(42L, manage.taskId());
    }

    /**
     * 关闭了根对象的工具只认 schema 里声明的 camelCase 键：框架在 executor 之前就拒掉未声明的
     * 顶层键，业务侧因此不再留第二套同义键——留着也永远收不到。嵌套对象不在根契约范围内，
     * 里面的别名（如 updates/stepContents 的 step_id）继续兜底。
     */
    @Test
    void bindsOnlyDeclaredKeysOnToolsThatClosedTheirObject() {
        UpdateChecklistStepArgument updateStep = ToolArgumentReader.read(
                "{\"checklistId\":1,\"stepId\":2,\"status\":\"DONE\",\"continueNextStep\":true,"
                        + "\"updates\":[{\"step_id\":22,\"status\":\"DONE\"}]}",
                UpdateChecklistStepArgument.class);
        assertEquals(1L, updateStep.getChecklistId());
        assertEquals(2L, updateStep.getStepId());
        assertTrue(updateStep.isContinueNextStep());
        assertEquals(22L, updateStep.getUpdates().getFirst().stepId(), "嵌套对象仍按别名绑定");

        ModifyChecklistArgument modify = ToolArgumentReader.read(
                "{\"checklistId\":1,\"newTitle\":\"标题\",\"stepContents\":[{\"step_id\":10,\"content\":\"c\"}],"
                        + "\"addSteps\":[\"s1\"],\"removeStepIds\":[3],\"orderedStepIds\":[10,11]}",
                ModifyChecklistArgument.class);
        assertEquals(1L, modify.getChecklistId());
        assertEquals("标题", modify.getNewTitle());
        assertEquals(10L, modify.getStepContents().getFirst().getStepId());
        assertEquals(List.of("s1"), modify.getAddSteps());
        assertEquals(List.of(3L), modify.getRemoveStepIds());
        assertEquals(List.of(10L, 11L), modify.getOrderedStepIds());

        CreateScheduledTaskArgument scheduled = ToolArgumentReader.read(
                "{\"title\":\"t\",\"inputText\":\"run\",\"scheduleType\":\"CRON\",\"cronExpression\":\"0 * * * *\","
                        + "\"targetSuccessCount\":3,\"maxConsecutiveRetries\":2,\"retryIntervalPercent\":50,\"runImmediately\":true}",
                CreateScheduledTaskArgument.class);
        assertEquals("run", scheduled.getInputText());
        assertEquals("CRON", scheduled.getScheduleType());
        assertEquals("0 * * * *", scheduled.getCronExpression());
        assertEquals(3, scheduled.getTargetSuccessCount());
        assertEquals(2, scheduled.getMaxConsecutiveRetries());
        assertEquals(50, scheduled.getRetryIntervalPercent());
        assertEquals(Boolean.TRUE, scheduled.getRunImmediately());

        CallSubAgentToolArgument subAgent = ToolArgumentReader.read(
                "{\"task\":\"t\",\"workDir\":\"D:/w\",\"agentId\":7,\"agentName\":\"dev\",\"sub_session_id\":\"forged\"}",
                CallSubAgentToolArgument.class);
        assertEquals("D:/w", subAgent.getWorkDir());
        assertEquals(7L, subAgent.getAgentId());
        assertEquals("dev", subAgent.getAgentName());
        assertNull(subAgent.getSubSessionId());
    }

    /** 顶层同义键已退场：它们不再是这些参数类的合法输入。 */
    @Test
    void noLongerBindsTopLevelSynonymKeysOnClosedTools() {
        GetChecklistArgument get = ToolArgumentReader.read("{\"checklist_id\":9}", GetChecklistArgument.class);
        assertNull(get.getChecklistId());

        DeleteScheduledTaskArgument delete = ToolArgumentReader.read("{\"task_id\":9}",
                DeleteScheduledTaskArgument.class);
        assertNull(delete.getTaskId());
    }
}
