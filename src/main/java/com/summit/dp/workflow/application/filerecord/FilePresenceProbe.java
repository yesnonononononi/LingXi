package com.summit.dp.workflow.application.filerecord;

/**
 * 「记录里那个文件此刻还在不在盘上」—— 改动清单标注「已删除」前的磁盘存在性判据。
 *
 * <p><b>为什么是一个端口</b>：清单上这一行要不要标「已删除」只取决于这一句答案，抽出来后每条语义
 * 都能在内存里验证，不必为单测造真文件；而且判据必须与回滚共用一处 —— 两边各写一套，
 * 迟早会一边把目录或符号链接当文件、另一边不认。</p>
 */
public interface FilePresenceProbe {

    /**
     * @param absolutePath 记录里存的绝对路径（文件工具登记时写的就是规范化后的绝对路径）
     * @return 该路径此刻是一个常规文件；目录、符号链接、已删除的路径一律为 {@code false}
     */
    boolean exists(String absolutePath);
}
