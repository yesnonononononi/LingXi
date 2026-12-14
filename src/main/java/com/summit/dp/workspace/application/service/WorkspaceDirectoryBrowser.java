package com.summit.dp.workspace.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.WorkspaceBrowseVO;
import com.summit.dp.workspace.application.policy.WorkspaceDirResolver;
import com.summit.dp.workspace.application.port.HostDirectoryPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * 后端目录浏览：桌面端连的不是本机后端时，工作区选择器的数据来源。
 *
 * <p>目录本身由 {@link HostDirectoryPort} 读，这里只负责排序与分页 —— 目录可能有几千条，
 * 一次全塞给界面会让选择器生成几千行 DOM。每页 {@link #PAGE_SIZE} 条，超出单目录上限的
 * 用 {@code capped} 告知「还有但不再列」。</p>
 */
@Service
@RequiredArgsConstructor
public class WorkspaceDirectoryBrowser {

    /** 单页条数：与预览面板目录树同口径。 */
    private static final int PAGE_SIZE = 200;
    /** 单目录可浏览上限：再大的目录在人眼里就是一锅粥，封顶并提示。 */
    private static final int MAX_ENTRIES = 2000;

    private final HostDirectoryPort lister;

    /**
     * 浏览一个目录；不传目录时只回起点信息（文件系统根 + 后端主目录）。
     *
     * @param path   目标目录，可空；非绝对路径或不存在由 {@link WorkspaceDirResolver} 拒绝
     * @param offset 分页偏移，负数或空按 0 处理
     */
    public Result<WorkspaceBrowseVO> browse(String path, Integer offset) {
        if (path == null || path.isBlank()) {
            Path home = lister.home();
            return Result.success(WorkspaceBrowseVO.roots(
                    lister.fileSystemRoots().stream().map(Path::toString).toList(),
                    home == null ? null : home.toString()));
        }
        Path dir = Path.of(WorkspaceDirResolver.resolveExisting(path));
        // 不在端口返回的列表上就地排序：能列目录不代表允许改那个列表。
        List<Path> children = lister.subdirectories(dir).stream()
                .sorted(Comparator.comparing(child -> child.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                .toList();

        int total = Math.min(children.size(), MAX_ENTRIES);
        int from = offset == null || offset < 0 ? 0 : Math.min(offset, total);
        int to = Math.min(from + PAGE_SIZE, total);
        List<WorkspaceBrowseVO.Entry> entries = children.subList(from, to).stream()
                .map(child -> new WorkspaceBrowseVO.Entry(child.getFileName().toString(), child.toString()))
                .toList();
        Path parent = dir.getParent();
        return Result.success(new WorkspaceBrowseVO(dir.toString(), parent == null ? null : parent.toString(),
                List.of(), null, entries, total, to < total, children.size() > MAX_ENTRIES));
    }
}
