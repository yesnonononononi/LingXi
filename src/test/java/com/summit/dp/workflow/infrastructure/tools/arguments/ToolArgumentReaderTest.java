package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.summit.dp.workflow.infrastructure.tools.terminal.backend.ManageCommandToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具参数是模型生成的，键名不可控：
 * 正式键要能解析、同义键要能兜住、真错要给一句能自愈的中文。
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
        assertTrue(wrongType.getMessage().startsWith("工具参数不符合 schema"), wrongType.getMessage());
        assertTrue(wrongType.getMessage().contains("description"), wrongType.getMessage());
        assertEquals(wrongType.getMessage(), wrongType.toString());

        ToolArgumentException brokenJson = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("{\"command\":", ExecuteCommandRequest.class));
        assertTrue(brokenJson.getMessage().startsWith("工具参数不是合法 JSON"), brokenJson.getMessage());

        ToolArgumentException blank = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("  ", ExecuteCommandRequest.class));
        assertTrue(blank.getMessage().startsWith("工具参数不能为空"), blank.getMessage());

        ToolArgumentException editBlank = assertThrows(ToolArgumentException.class,
                () -> ToolArgumentReader.read("  ", EditFileRequest.class));
        assertTrue(editBlank.getMessage().contains("edits"), editBlank.getMessage());
        assertFalse(editBlank.getMessage().contains("new_text"), editBlank.getMessage());
    }

    @Test
    void bindsSnakeCaseAliasesWithoutExposingInternalFields() {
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
                "{\"attachment_id\":\"att-1\",\"start_page\":2,\"end_page\":5,\"mode\":\"text\"}",
                ReadDocumentRequest.class);
        assertEquals("att-1", readDoc.getAttachmentId());
        assertEquals(2, readDoc.getStartPage());
        assertEquals(5, readDoc.getEndPage());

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

        UpdateChecklistStepArgument updateStep = ToolArgumentReader.read(
                "{\"checklist_id\":1,\"step_id\":2,\"status\":\"DONE\",\"continue_next_step\":true,"
                        + "\"updates\":[{\"step_id\":22,\"status\":\"DONE\"}]}",
                UpdateChecklistStepArgument.class);
        assertEquals(1L, updateStep.getChecklistId());
        assertEquals(2L, updateStep.getStepId());
        assertTrue(updateStep.isContinueNextStep());
        assertEquals(22L, updateStep.getUpdates().getFirst().stepId());

        ModifyChecklistArgument modify = ToolArgumentReader.read(
                "{\"checklist_id\":1,\"new_title\":\"标题\",\"step_contents\":[{\"step_id\":10,\"content\":\"c\"}],"
                        + "\"add_steps\":[\"s1\"],\"remove_step_ids\":[3],\"ordered_step_ids\":[10,11]}",
                ModifyChecklistArgument.class);
        assertEquals(1L, modify.getChecklistId());
        assertEquals("标题", modify.getNewTitle());
        assertEquals(10L, modify.getStepContents().getFirst().getStepId());
        assertEquals(List.of("s1"), modify.getAddSteps());
        assertEquals(List.of(3L), modify.getRemoveStepIds());
        assertEquals(List.of(10L, 11L), modify.getOrderedStepIds());

        CreateScheduledTaskArgument scheduled = ToolArgumentReader.read(
                "{\"title\":\"t\",\"input_text\":\"run\",\"schedule_type\":\"CRON\",\"cron_expression\":\"0 * * * *\","
                        + "\"target_success_count\":3,\"max_consecutive_retries\":2,\"retry_interval_percent\":50,\"run_immediately\":true}",
                CreateScheduledTaskArgument.class);
        assertEquals("run", scheduled.getInputText());
        assertEquals("CRON", scheduled.getScheduleType());
        assertEquals("0 * * * *", scheduled.getCronExpression());
        assertEquals(3, scheduled.getTargetSuccessCount());
        assertEquals(2, scheduled.getMaxConsecutiveRetries());
        assertEquals(50, scheduled.getRetryIntervalPercent());
        assertEquals(Boolean.TRUE, scheduled.getRunImmediately());

        CallSubAgentToolArgument subAgent = ToolArgumentReader.read(
                "{\"task\":\"t\",\"work_dir\":\"D:/w\",\"agent_id\":7,\"agent_name\":\"dev\",\"sub_session_id\":\"forged\"}",
                CallSubAgentToolArgument.class);
        assertEquals("D:/w", subAgent.getWorkDir());
        assertEquals(7L, subAgent.getAgentId());
        assertEquals("dev", subAgent.getAgentName());
        assertNull(subAgent.getSubSessionId());
    }
}
