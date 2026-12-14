package com.summit.dp.workspace;

import com.summit.dp.shared.vo.WorkspaceBrowseVO;
import com.summit.dp.workspace.application.port.HostDirectoryPort;
import com.summit.dp.workspace.application.service.WorkspaceDirectoryBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 后端目录浏览的排序、分页与封顶口径。
 */
class WorkspaceDirectoryBrowserTest {

    @TempDir
    Path temporary;

    @Test
    void withoutPathReturnsRootsAndHomeOnly() {
        HostDirectoryPort port = mock(HostDirectoryPort.class);
        when(port.fileSystemRoots()).thenReturn(List.of(Path.of("/")));
        when(port.home()).thenReturn(Path.of("/home/dev"));

        WorkspaceBrowseVO view = new WorkspaceDirectoryBrowser(port).browse(null, null).getData();

        assertEquals(List.of(Path.of("/").toString()), view.roots());
        assertEquals(Path.of("/home/dev").toString(), view.home());
        assertTrue(view.entries().isEmpty());
        assertFalse(view.hasMore());
    }

    @Test
    void sortsChildrenCaseInsensitivelyAndNormalizesThePath() throws IOException {
        Path project = Files.createDirectory(temporary.resolve("project"));
        HostDirectoryPort port = mock(HostDirectoryPort.class);
        when(port.subdirectories(project.toRealPath()))
                .thenReturn(List.of(project.resolve("beta"), project.resolve("Alpha")));

        WorkspaceBrowseVO view = new WorkspaceDirectoryBrowser(port).browse(project.toString(), 0).getData();

        assertEquals(List.of("Alpha", "beta"), view.entries().stream().map(WorkspaceBrowseVO.Entry::name).toList());
        assertEquals(project.toRealPath().toString(), view.path());
        assertEquals(project.toRealPath().getParent().toString(), view.parent());
    }

    @Test
    void paginatesWithPageSizeTwoHundred() throws IOException {
        Path project = Files.createDirectory(temporary.resolve("project"));
        HostDirectoryPort port = mock(HostDirectoryPort.class);
        when(port.subdirectories(project.toRealPath())).thenReturn(IntStream.range(0, 205)
                .mapToObj(index -> project.resolve("dir" + index)).toList());
        WorkspaceDirectoryBrowser browser = new WorkspaceDirectoryBrowser(port);

        WorkspaceBrowseVO first = browser.browse(project.toString(), 0).getData();
        assertEquals(200, first.entries().size());
        assertEquals(205, first.total());
        assertTrue(first.hasMore());
        assertFalse(first.capped());

        WorkspaceBrowseVO second = browser.browse(project.toString(), 200).getData();
        assertEquals(5, second.entries().size());
        assertFalse(second.hasMore());

        WorkspaceBrowseVO beyond = browser.browse(project.toString(), 900).getData();
        assertTrue(beyond.entries().isEmpty(), "越界偏移不能抛异常，也不能回绕到开头");
    }

    @Test
    void capsOversizedDirectoryInsteadOfListingEverything() throws IOException {
        Path project = Files.createDirectory(temporary.resolve("project"));
        HostDirectoryPort port = mock(HostDirectoryPort.class);
        when(port.subdirectories(project.toRealPath())).thenReturn(IntStream.range(0, 2001)
                .mapToObj(index -> project.resolve("dir" + index)).toList());

        WorkspaceBrowseVO view = new WorkspaceDirectoryBrowser(port).browse(project.toString(), 0).getData();

        assertEquals(2000, view.total());
        assertTrue(view.capped());
        assertTrue(view.hasMore());
    }
}
