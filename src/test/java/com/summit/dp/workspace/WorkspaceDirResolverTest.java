package com.summit.dp.workspace;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workspace.application.policy.WorkspaceDirResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 宿主目录解析：目录属于后端那台机器，落库前必须归一化成真实绝对路径。
 */
class WorkspaceDirResolverTest {

    @TempDir
    Path temporary;

    @Test
    void resolvesExistingDirectoryToRealPath() throws IOException {
        Path project = Files.createDirectory(temporary.resolve("project"));
        Files.createDirectory(project.resolve("nested"));

        assertEquals(project.toRealPath().toString(),
                WorkspaceDirResolver.resolveExisting(project.resolve("nested/..").toString()));
    }

    @Test
    void expandsHomeToBackendUserHome() throws IOException {
        assertEquals(Path.of(System.getProperty("user.home")).toRealPath().toString(),
                WorkspaceDirResolver.resolveExisting("~"));
    }

    @Test
    void rejectsBlankRelativeAndMissingDirectories() {
        assertThrows(ClientException.class, () -> WorkspaceDirResolver.resolveExisting("  "));
        assertThrows(ClientException.class, () -> WorkspaceDirResolver.resolveExisting("relative/dir"));
        assertThrows(ClientException.class,
                () -> WorkspaceDirResolver.resolveExisting(temporary.resolve("missing").toString()));
    }

    @Test
    void comparesPathsIgnoringTrailingSeparatorAndRelativeSegments() {
        Path project = temporary.resolve("project");

        assertTrue(WorkspaceDirResolver.samePath(WorkspaceDirResolver.normalize(project.toString()),
                project + File.separator));
        assertTrue(WorkspaceDirResolver.samePath(WorkspaceDirResolver.normalize(project.toString()),
                project.resolve("nested/..").toString()));
        assertFalse(WorkspaceDirResolver.samePath(WorkspaceDirResolver.normalize(project.toString()),
                temporary.toString()));
        assertFalse(WorkspaceDirResolver.samePath(null, project.toString()),
                "入参为空时不能把任何记录当成同一目录");
    }
}
