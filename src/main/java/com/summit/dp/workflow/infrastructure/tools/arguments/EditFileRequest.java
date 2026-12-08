package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** edit_file 的参数：目标文件与同一文件内的若干处局部编辑。 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EditFileRequest {
    private String path;
    private List<EditOperation> edits;
}
