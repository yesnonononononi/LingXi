package com.summit.dp.workspace;

import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workspace.application.command.WorkspaceCommand;
import com.summit.dp.workspace.application.convert.WorkspaceConverter;
import com.summit.dp.workspace.application.port.WorkspaceSessionPurgePort;
import com.summit.dp.workspace.application.service.impl.WorkspaceServiceImpl;
import com.summit.dp.workspace.domain.model.Workspace;
import com.summit.dp.workspace.domain.repository.WorkspaceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登记工作空间时的目录口径：存的是后端解析出来的真实绝对路径，看不到的目录直接拒。
 */
class WorkspaceAddTest {

    @TempDir
    Path temporary;

    @Test
    void storesResolvedAbsolutePath() throws IOException {
        WorkspaceRepository repository = mock(WorkspaceRepository.class);
        when(repository.saveAndReturnId(any())).thenReturn(7L);
        WorkspaceServiceImpl service = new WorkspaceServiceImpl(repository,
                mock(WorkspaceConverter.class), mock(WorkspaceSessionPurgePort.class),
                mock(WorkflowRunService.class));
        Path project = Files.createDirectory(temporary.resolve("project"));
        Files.createDirectory(project.resolve("nested"));

        assertEquals(7L, service.add(new WorkspaceCommand("project", project.resolve("nested/..").toString())).getData());

        ArgumentCaptor<Workspace> captor = ArgumentCaptor.forClass(Workspace.class);
        verify(repository).saveAndReturnId(captor.capture());
        assertEquals(project.toRealPath().toString(), captor.getValue().getHostDir());
    }

    @Test
    void rejectsDirectoryTheBackendCannotSee() {
        WorkspaceServiceImpl service = new WorkspaceServiceImpl(mock(WorkspaceRepository.class),
                mock(WorkspaceConverter.class), mock(WorkspaceSessionPurgePort.class),
                mock(WorkflowRunService.class));

        assertThrows(ClientException.class,
                () -> service.add(new WorkspaceCommand("ghost", temporary.resolve("ghost").toString())));
    }
}
