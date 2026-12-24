package com.summit.lx.ssh.application;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.ssh.application.port.SshRemoteDeployer;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SshRemoteDeployServiceTest {

    @Test
    void openTunnelResolvesTargetAndNormalizesBlankProfile() {
        SshHostService hostService = mock(SshHostService.class);
        SshRemoteDeployer deployer = mock(SshRemoteDeployer.class);
        SshTarget target = new SshTarget("example.com", 22, "root", List.of(), null);
        SshRemoteDeployer.TunnelResult expected = new SshRemoteDeployer.TunnelResult(
                "root@example.com:22", "http://127.0.0.1:50001", "inst-1", "SHA256:abc", "0.0.35", 1, null);

        when(hostService.resolve("alt", null)).thenReturn(target);
        when(deployer.openTunnel(any())).thenReturn(expected);

        SshRemoteDeployService service = new SshRemoteDeployService(hostService, deployer);
        SshRemoteDeployer.TunnelResult actual = service.openTunnel(
                new SshRemoteDeployService.TunnelRequest("alt", null, "  "));

        assertSame(expected, actual);
        ArgumentCaptor<SshRemoteDeployer.TunnelSpec> captor =
                ArgumentCaptor.forClass(SshRemoteDeployer.TunnelSpec.class);
        verify(deployer).openTunnel(captor.capture());
        assertEquals(target, captor.getValue().target());
        assertEquals("default", captor.getValue().profile());
    }

    @Test
    void openTunnelRejectsUnsafeProfile() {
        SshHostService hostService = mock(SshHostService.class);
        SshRemoteDeployer deployer = mock(SshRemoteDeployer.class);
        when(hostService.resolve("alt", null))
                .thenReturn(new SshTarget("example.com", 22, "root", List.of(), null));

        SshRemoteDeployService service = new SshRemoteDeployService(hostService, deployer);
        assertThrows(ClientException.class, () -> service.openTunnel(
                new SshRemoteDeployService.TunnelRequest("alt", null, "../bad")));
    }

    @Test
    void closeAllTunnelsDelegatesToDeployer() {
        SshHostService hostService = mock(SshHostService.class);
        SshRemoteDeployer deployer = mock(SshRemoteDeployer.class);

        new SshRemoteDeployService(hostService, deployer).closeAllTunnels();
        verify(deployer).closeAllTunnels();
    }
}
