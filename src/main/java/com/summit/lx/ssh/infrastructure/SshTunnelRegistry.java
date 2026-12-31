package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.domain.model.SshTarget;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.client.session.forward.ExplicitPortForwardingTracker;
import org.apache.sshd.common.util.net.SshdSocketAddress;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * SSH 本地端口转发的持有者：把远端回环端口映射到本机，供前端把远端后端当成普通后端来用。
 *
 * <p>隧道必须活得比一次部署调用久，所以它的会话单独开、由这里持有；同一台主机同一 profile
 * 重连时先关旧的再开新的，进程退出时统一关闭。远端后端只绑 {@code 127.0.0.1}，不经隧道不对外开放。</p>
 */
@Slf4j
@Component
public class SshTunnelRegistry {

    private static final long CONNECT_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(10);

    private final Map<String, Tunnel> tunnels = new ConcurrentHashMap<>();

    /**
     * 一个本地转发的全部句柄。
     *
     * @param client    持有会话的客户端
     * @param session   已认证会话
     * @param tracker   转发句柄，close 即撤掉本地监听
     * @param localPort 本机监听端口
     */
    private record Tunnel(SshClient client, ClientSession session, ExplicitPortForwardingTracker tracker,
                          int localPort) {

        void close() {
            try {
                tracker.close();
            } catch (IOException e) {
                log.debug("关闭 SSH 端口转发失败: {}", e.getMessage());
            }
            session.close(true);
            stopClient();
        }

        /** 停掉持有会话的客户端，把它的 IO 线程一起收尾。 */
        void stopClient() {
            if (client.isStarted()) {
                client.stop();
            }
        }
    }

    /**
     * 打开（或重建）通往 {@code 127.0.0.1:<remotePort>} 的本地转发。
     *
     * @return 本机监听端口；调用方据此拼 {@code http://127.0.0.1:<port>} 作为后端地址
     */
    public synchronized int open(String key, SshTarget target, Path knownHostsFile, int remotePort)
            throws IOException {
        return open(key, target, knownHostsFile, remotePort, SshClientSetup.knownHostsVerifier(knownHostsFile));
    }

    /** 打开（或重建）本地转发并允许调用方传入自定义主机密钥校验器以保留拒绝归因。 */
    synchronized int open(String key, SshTarget target, Path knownHostsFile, int remotePort,
                          ServerKeyVerifier verifier) throws IOException {
        close(key);
        SshClient client = SshClientSetup.newClient(verifier);
        client.start();
        ClientSession session = null;
        ExplicitPortForwardingTracker tracker = null;
        try {
            session = SshClientSetup.connect(client, target, CONNECT_TIMEOUT_MILLIS);
            tracker = session.createLocalPortForwardingTracker(
                    new SshdSocketAddress("127.0.0.1", 0),
                    new SshdSocketAddress("127.0.0.1", remotePort));
            int localPort = tracker.getBoundAddress().getPort();
            Tunnel tunnel = new Tunnel(client, session, tracker, localPort);
            tunnels.put(key, tunnel);
            // 会话自己断掉时（空闲超时、对端关闭、网络中断）台账必须跟着撤销，否则死条目越攒越多
            session.addCloseFutureListener(closed -> releaseClosedSession(key, tunnel));
            return localPort;
        } catch (IOException | RuntimeException e) {
            releaseFailedOpen(client, session, tracker);
            throw e;
        }
    }

    /**
     * 开隧道中途失败：逐项收尾，任一步抛错不影响其余 —— 否则半成品会话会带着 IO 线程一起泄漏。
     */
    private static void releaseFailedOpen(SshClient client, ClientSession session,
                                         ExplicitPortForwardingTracker tracker) {
        if (tracker != null) {
            try {
                tracker.close();
            } catch (IOException e) {
                log.debug("失败收尾时关闭端口转发失败: {}", e.getMessage());
            }
        }
        if (session != null) {
            session.close(true);
        }
        if (client.isStarted()) {
            client.stop();
        }
    }

    /** 关掉某台主机的隧道；没有就什么都不做。 */
    public synchronized void close(String key) {
        Tunnel existing = tunnels.remove(key);
        if (existing != null) {
            existing.close();
        }
    }

    /** 关闭除 {@code keepKey} 外的所有隧道，确保新隧道验证成功前不误杀当前在用隧道。 */
    public synchronized void closeExcept(String keepKey) {
        for (String key : List.copyOf(tunnels.keySet())) {
            if (!key.equals(keepKey)) {
                close(key);
            }
        }
    }

    /** 该主机当前是否还持有一条隧道；会话自然断开后必须为 {@code false}。 */
    boolean holds(String key) {
        return tunnels.containsKey(key);
    }

    /**
     * 会话自己断了：把这条台账摘掉并停掉它的客户端。
     *
     * <p>条目已被 {@link #close(String)} 摘走、或同一台主机已换了新隧道时，
     * {@code remove(key, tunnel)} 取不到旧对象，这里就什么都不做 —— 既不误删新隧道，也不重复释放。</p>
     *
     * <p>停客户端必须另起一条线程：该回调跑在 SSHD 自己的 NIO2 IO 线程上，而 {@code SshClient.stop()}
     * 会关掉自己那个 IO 组并等它终止，在 IO 线程上同步等就是等自己。</p>
     */
    private void releaseClosedSession(String key, Tunnel tunnel) {
        if (!tunnels.remove(key, tunnel)) {
            return;
        }
        log.debug("SSH 隧道会话已断开，已从台账摘除: {}", key);
        Thread.ofVirtual().name("ssh-tunnel-release").start(tunnel::stopClient);
    }

    @PreDestroy
    void closeAll() {
        for (String key : List.copyOf(tunnels.keySet())) {
            close(key);
        }
    }
}
