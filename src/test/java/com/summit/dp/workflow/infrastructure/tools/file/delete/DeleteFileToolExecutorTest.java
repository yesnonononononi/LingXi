package com.summit.dp.workflow.infrastructure.tools.file.delete;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.dp.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import com.summit.runtime.workspace.LocalWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * delete_file 的改动登记：删除要能在「本轮改动」清单里看出来删了多少。
 *
 * <p>记录模型只认「内容变化」一种语义，所以删除登记成「旧内容 → 空」的差异：
 * 基线留在删除前的全文（回滚靠它回填），净改动就是被拿掉的整份内容。
 * 读不出文本的文件（二进制、非 UTF-8）删除照做、不登记 —— 能删的东西比能记的东西多得多。</p>
 */
class DeleteFileToolExecutorTest {

    private static final String EXECUTION_ID = "delete-test";

    @TempDir
    Path root;

    private final ObjectMapper mapper = new ObjectMapper();
    private final DefaultFileRecordManager records = new DefaultFileRecordManager(new InMemoryFileRecordStore());
    private final DeleteFileToolExecutor deleter = new DeleteFileToolExecutor(mapper,
            new FileEditRecorder(new EditDiffer(), records));

    @Test
    void deleteRegistersTheRemovedContentAsReplayableRecord() throws Exception {
        Path target = root.resolve("demo.txt");
        Files.writeString(target, "alpha\nbeta\n");

        ToolExecuteResult result = this.delete("demo.txt");

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertFalse(Files.exists(target), "删完必须真的不在了");
        List<FileRecord> list = records.listRecords(EXECUTION_ID);
        assertEquals(1, list.size(), "删除必须留下一条可重放的改动记录");
        FileRecord record = list.getFirst();
        assertEquals(target.toAbsolutePath().normalize().toString(), record.filePath());
        assertEquals("alpha\nbeta\n", record.baseline(), "基线是删除前的全文，回滚要拿它回填");
        assertEquals(0, record.plusLines());
        assertEquals(2, record.minusLines(), "净改动是整份内容被拿掉的行数");
        Map<?, ?> fileEdit = (Map<?, ?>) result.getToolMetaData().get("fileEdit");
        assertNotNull(fileEdit, "登记成功必须广播 fileEdit 元数据，卡片靠它取差异与行数");
        assertNotNull(fileEdit.get("recordId"));
        assertEquals(2, fileEdit.get("minusLines"));
    }

    @Test
    void binaryFileIsDeletedWithoutBeingRecorded() throws Exception {
        Path target = root.resolve("blob.bin");
        Files.write(target, new byte[]{'a', 0, 'b'});

        ToolExecuteResult result = this.delete("blob.bin");

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertFalse(Files.exists(target), "记不了差异不能升级成删不掉");
        assertTrue(records.listRecords(EXECUTION_ID).isEmpty(), "二进制文件不登记成文本差异");
        assertFalse(result.getToolOutput().contains("minusLines"), result.getToolOutput());
    }

    @Test
    void nonUtf8FileIsDeletedWithoutBeingRecorded() throws Exception {
        Path target = root.resolve("gbk.txt");
        Files.write(target, "中文".getBytes(Charset.forName("GBK")));

        ToolExecuteResult result = this.delete("gbk.txt");

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertFalse(Files.exists(target));
        assertTrue(records.listRecords(EXECUTION_ID).isEmpty(), "非 UTF-8 的字节不能按文本登记");
    }

    private ToolExecuteResult delete(String path) throws Exception {
        return deleter.execute(ToolExecution.builder()
                .workspace(new LocalWorkspace(EXECUTION_ID, root.toString()))
                .executionId(EXECUTION_ID)
                .turnId("turn")
                .attributes(AgentPermissionMode.toAttributes(AgentPermissionMode.APPROVAL_REQUIRED))
                .args(mapper.writeValueAsString(Map.of("path", path)))
                .build());
    }
}
