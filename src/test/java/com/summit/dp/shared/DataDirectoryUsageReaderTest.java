package com.summit.dp.shared;

import com.summit.dp.shared.storage.DataDirectoryUsageReader.UsageEntry;
import com.summit.dp.shared.storage.DataDirectoryUsageReader.UsageReport;
import com.summit.dp.shared.storage.LocalDataDirectoryUsageReader;
import com.summit.dp.shared.storage.StorageLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 占用构成只报文件系统口径：按已登记的根目录分类 + 数据库整文件一条，未登记目录不计入。
 */
class DataDirectoryUsageReaderTest {

    @TempDir
    Path dataDir;

    @Test
    void reportsEachRegisteredRootAndTheDatabaseFileOnly() throws Exception {
        write("checkpoints/500/abc.json", 300);
        write("checkpoints/500/def.json", 200);
        write("images/10/img.png", 60);
        write("attachments/10/files/a.bin", 120);
        // 历史残留的未登记目录不属于任何类别，不进统计
        write("pending-attachments/9/old.bin", 999);
        Files.write(new StorageLayout(dataDir).databaseFile(), new byte[512]);

        UsageReport report = new LocalDataDirectoryUsageReader(dataDir.toString()).read();

        assertEquals(List.of("CHECKPOINTS", "IMAGES", "ATTACHMENTS", "DATABASE"),
                report.entries().stream().map(UsageEntry::key).toList());
        assertEquals(500, entry(report, "CHECKPOINTS").bytes());
        assertEquals(2, entry(report, "CHECKPOINTS").fileCount());
        assertEquals(60, entry(report, "IMAGES").bytes());
        assertEquals(120, entry(report, "ATTACHMENTS").bytes());
        assertEquals(512, entry(report, "DATABASE").bytes());
        assertEquals(1, entry(report, "DATABASE").fileCount());
        assertEquals(500 + 60 + 120 + 512, report.totalBytes());
        assertFalse(report.partial());
    }

    @Test
    void marksPartialWhenTheScanBudgetRunsOut() throws Exception {
        write("checkpoints/500/abc.json", 300);
        write("checkpoints/500/def.json", 300);

        UsageReport report = new LocalDataDirectoryUsageReader(dataDir.toString(), 0L).read();

        assertTrue(report.partial(), "时限耗尽必须如实标注 partial，不能拿截断数字冒充完整合计");
        assertEquals(List.of("CHECKPOINTS"), report.entries().stream().map(UsageEntry::key).toList());
    }

    private void write(String relative, int bytes) throws Exception {
        Path file = dataDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[bytes]);
    }

    private static UsageEntry entry(UsageReport report, String key) {
        return report.entries().stream().filter(item -> item.key().equals(key)).findFirst()
                .orElseThrow(() -> new AssertionError("缺少类别: " + key));
    }
}
