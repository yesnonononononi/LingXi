package com.summit.dp.workflow.infrastructure.tools.file.edit;

import com.github.difflib.DiffUtils;
import com.github.difflib.UnifiedDiffUtils;
import com.github.difflib.patch.Patch;
import com.summit.dp.workflow.infrastructure.tools.file.record.ContentLines;
import com.summit.dp.workflow.infrastructure.tools.file.record.DiffResult;
import com.summit.dp.workflow.infrastructure.tools.file.record.Differ;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Slf4j
public class EditDiffer implements Differ {

    public DiffResult diff(Path path, String newContent) {
        try {
            String oldContent = Files.readString(path);
            return diff(path.toString(),oldContent, newContent);
        } catch (Exception e) {
            return DiffResult.fail("diff failed"+e.getMessage());
        }

    }

    public DiffResult diff(String fileName,String oldContent, String newContent) {
        try {
            List<String> oldList = ContentLines.split(oldContent);
            List<String> newList = ContentLines.split(newContent);

            Patch<String> patch = DiffUtils.diff(oldList, newList);

            List<String> diff = UnifiedDiffUtils.generateUnifiedDiff(fileName, fileName, oldList, patch, 3);
            log.debug("生成文件差异: filePath={}, lineCount={}", fileName, diff.size());
            return DiffResult.success(diff);

        } catch (Exception e) {
            return DiffResult.fail("diff failed"+e.getMessage());
        }
    }
}
