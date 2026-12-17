package com.summit.dp.workflow.infrastructure.tools.file;

import com.summit.dp.workflow.infrastructure.tools.file.edit.EditLineRange;
import com.summit.dp.workflow.infrastructure.tools.file.record.ContentLines;

import java.util.List;

/**
 * 一次已落盘的文件改动，供登记与前端定位共用。
 *
 * @param diffName 差异头部显示的路径，即用户传入的原样路径
 * @param filePath 绝对路径，记录与前端定位都认它
 * @param oldContent 改动前全文；{@code null} 表示文件原本不存在
 * @param ranges 每处改动的行号区间，按请求顺序排列，至少一项
 */
public record FileMutation(String diffName, String filePath, String oldContent, String newContent,
                           List<EditLineRange> ranges) {

    /**
     * 整份文件被删除：旧内容清空成空文件。
     *
     * <p>记录模型只认「内容变化」一种语义，删除就表达为「旧内容 → 空」。这样删掉之后又新建
     * （{@code write_file CREATE} 的改前内容也是空）还能接在同一条重放链上；清单侧仍列出这一行，
     * 靠磁盘存在性把它标成「已删除」。行号区间给整份文件：旧侧全部行，新侧不存在（填 0）。</p>
     *
     * @param oldContent 删除前的全文，由调用方在删之前读出来
     */
    public static FileMutation deletion(String diffName, String filePath, String oldContent) {
        int lines = ContentLines.split(oldContent).size();
        return new FileMutation(diffName, filePath, oldContent, "",
                List.of(new EditLineRange(lines == 0 ? 0 : 1, lines, 0, 0)));
    }

    /** 基线为 {@code null} 才算新建；文件为空但存在时不算。 */
    public boolean created() {
        return oldContent == null;
    }
}
