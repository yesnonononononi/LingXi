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
 * @param newContent 改动后全文；无文本内容的产物（生图）给空串，两侧本来就没有可比的行
 * @param ranges 每处改动的行号区间，按请求顺序排列，至少一项
 * @param contentDigest 改动后摘要的显式值；{@code null} 表示由登记器按 {@code newContent} 现算
 *                      （无文本内容时只能显式给出落盘字节的摘要）
 */
public record FileMutation(String diffName, String filePath, String oldContent, String newContent,
                           List<EditLineRange> ranges, String contentDigest) {

    /** 该侧不存在时的行号区间：无文本行可标。 */
    private static final List<EditLineRange> NO_TEXT_LINES = List.of(new EditLineRange(0, 0, 0, 0));

    /** 文本改动：改后摘要由登记器按改后正文现算。 */
    public FileMutation(String diffName, String filePath, String oldContent, String newContent,
                        List<EditLineRange> ranges) {
        this(diffName, filePath, oldContent, newContent, ranges, null);
    }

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

    /**
     * 无文本内容的产物（生图落盘的新图片）：本次执行新建了它，此外没有可比较的文本。
     *
     * <p><b>不硬凑文本差异</b>：把二进制内容当文本登记就是编数据 —— 行数、上下文行都会是假的。
     * 这里如实表达「两侧都没有文本行」（差异为空、行数 0/0），只把字节摘要一起带上：
     * 回滚要靠它认出「这个文件还是不是它」。</p>
     *
     * @param filePath      产物的绝对路径
     * @param contentDigest 落盘字节的摘要（{@code ContentDigest.computeBytes}）
     */
    public static FileMutation artifact(String filePath, String contentDigest) {
        return new FileMutation(filePath, filePath, null, "", NO_TEXT_LINES, contentDigest);
    }

    /** 基线为 {@code null} 才算新建；文件为空但存在时不算。 */
    public boolean created() {
        return oldContent == null;
    }
}
