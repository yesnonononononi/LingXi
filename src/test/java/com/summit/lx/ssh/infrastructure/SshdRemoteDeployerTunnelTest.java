package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.application.RemoteConfigBundle;
import com.summit.lx.ssh.application.port.BackendBundleResolver;
import com.summit.lx.ssh.application.port.SshRemoteDeployer;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import com.summit.lx.ssh.domain.model.RemoteDeployStage;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.anyString;

class SshdRemoteDeployerTunnelTest {

    @Test
    void classifyReadyStatusMapsStandardResponses() {
        assertEquals(SshdRemoteDeployer.ReadyProbe.READY, SshdRemoteDeployer.classifyReadyStatus(200));
        assertEquals(SshdRemoteDeployer.ReadyProbe.STARTING, SshdRemoteDeployer.classifyReadyStatus(503));
        assertEquals(SshdRemoteDeployer.ReadyProbe.UNEXPECTED, SshdRemoteDeployer.classifyReadyStatus(404));
        assertEquals(SshdRemoteDeployer.ReadyProbe.UNEXPECTED, SshdRemoteDeployer.classifyReadyStatus(500));
    }

    @Test
    void openTunnelRejectsProxyJumpWithoutClosingExistingTunnels() {
        SshTunnelRegistry tunnels = mock(SshTunnelRegistry.class);
        SshdRemoteDeployer deployer = new SshdRemoteDeployer(
                tunnels, mock(BackendBundleResolver.class), mock(RemoteConfigBundle.class));
        SshTarget jumpTarget = new SshTarget("example.com", 22, "root", List.of(), "bastion");

        SshRemoteDeployer.TunnelResult result = deployer.openTunnel(
                new SshRemoteDeployer.TunnelSpec(jumpTarget, "default", Path.of("known_hosts")));

        assertNotNull(result.failure());
        assertEquals(RemoteDeployStage.PROBE, result.failure().stage());
        assertEquals(RemoteDeployFailureCode.PROXY_JUMP_UNSUPPORTED, result.failure().code());
        verify(tunnels, never()).closeAll();
        verify(tunnels, never()).closeExcept(anyString());
    }
}
