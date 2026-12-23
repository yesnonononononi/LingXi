package com.summit.lx.shared.vo;

import java.util.List;

/**
 * 后端目录浏览视图：工作区选择器在「后端不在本机」时的数据源。
 *
 * @param path    当前目录（绝对路径）；未指定目录时为空
 * @param parent  上级目录；已在根或未指定目录时为空
 * @param roots   文件系统根，仅在未指定目录时返回
 * @param home    后端用户主目录，仅在未指定目录时返回；取不到为空
 * @param entries 本页子目录
 * @param total   本目录可浏览的子目录总数（封顶后）
 * @param hasMore 是否还有下一页
 * @param capped  子目录数超过单目录上限，剩余不再列出
 */
public record WorkspaceBrowseVO(
        String path,
        String parent,
        List<String> roots,
        String home,
        List<Entry> entries,
        int total,
        boolean hasMore,
        boolean capped
) {

    /** 一个子目录。 */
    public record Entry(String name, String path) {
    }

    /** 起点视图：只给根与主目录，不列任何目录内容。 */
    public static WorkspaceBrowseVO roots(List<String> roots, String home) {
        return new WorkspaceBrowseVO(null, null, roots, home, List.of(), 0, false, false);
    }
}
