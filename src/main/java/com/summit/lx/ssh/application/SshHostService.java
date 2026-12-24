package com.summit.lx.ssh.application;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.ssh.application.SshConfigParser.Parsed;
import com.summit.lx.ssh.application.port.SshHostProber;
import com.summit.lx.ssh.domain.model.SshConfigHost;
import com.summit.lx.ssh.domain.model.SshProbeResult;
import com.summit.lx.ssh.domain.model.SshTarget;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * SSH 主机的两块能力：按 config 列出可选主机、对一台主机做一次探测。
 *
 * <p>「手输目标」与「config 别名」在同一个入口收敛：不含 {@code @} 与 {@code :} 的输入先按 config
 * 别名查，查不到再当裸主机名用。缺省 config 不存在只是「没有可选主机」，显式指定的路径不存在则报错 ——
 * 列出与探测共用这一条判据。</p>
 */
@Service
@RequiredArgsConstructor
public class SshHostService {

    private final SshHostProber prober;

    public record ConfigView(String configPath, boolean exists, List<SshConfigHost> hosts, List<String> warnings) {
    }

    public record ProbeRequest(String target, String configPath) {
    }

    /** 列出 config 中声明的字面 Host；{@code configPath} 为空时读 {@code ~/.ssh/config}。 */
    public ConfigView listHosts(String configPath) {
        Path file = resolveConfigFile(configPath);
        if (!Files.isRegularFile(file)) {
            return new ConfigView(file.toString(), false, List.of(), List.of());
        }
        Parsed parsed = readHosts(file);
        return new ConfigView(file.toString(), true, parsed.hosts(), parsed.warnings());
    }

    /** 探测一台主机：{@code target} 可以是 config 别名，也可以是 {@code [user@]host[:port]}。 */
    public SshProbeResult probe(ProbeRequest request) {
        SshTarget target = resolve(request == null ? null : request.target(),
                request == null ? null : request.configPath());
        return prober.probe(target, SshPaths.defaultKnownHostsFile());
    }

    /** 把输入收敛成一个可连接目标；探测与远端部署共用这一条判据。 */
    public SshTarget resolve(String target, String configPath) {
        if (target == null || target.isBlank()) {
            throw new ClientException("SSH 目标不能为空");
        }
        return resolveTarget(target.trim(), resolveConfigFile(configPath));
    }

    /** 解析 config 路径并校验显式指定的路径是否存在。 */
    private static Path resolveConfigFile(String configPath) {
        boolean explicit = configPath != null && !configPath.isBlank();
        Path file = explicit ? Path.of(SshPaths.expandHome(configPath)) : SshPaths.defaultConfigFile();
        if (explicit && !Files.isRegularFile(file)) {
            throw new ClientException("SSH 配置文件不存在: " + file);
        }
        return file;
    }

    private SshTarget resolveTarget(String raw, Path configFile) {
        if (!raw.contains("@") && !raw.contains(":") && Files.isRegularFile(configFile)) {
            Parsed parsed = readHosts(configFile);
            Optional<SshConfigHost> host = parsed.hosts().stream()
                    .filter(item -> item.alias().equalsIgnoreCase(raw))
                    .findFirst();
            if (host.isPresent()) {
                return withLocalUser(host.get().toTarget());
            }
            Optional<String> skipped = parsed.skippedReason(raw);
            if (skipped.isPresent()) {
                throw new ClientException(skipped.get());
            }
        }
        try {
            return withLocalUser(SshTarget.parse(raw));
        } catch (IllegalArgumentException e) {
            throw new ClientException(e.getMessage(), e);
        }
    }

    /** 配置与目标串都可能不指定用户：OpenSSH 此时用本机用户名。 */
    private static SshTarget withLocalUser(SshTarget target) {
        if (target.user() != null) {
            return target;
        }
        return new SshTarget(target.host(), target.port(), System.getProperty("user.name"),
                target.identityFiles(), target.proxyJump());
    }

    private static Parsed readHosts(Path file) {
        try {
            return SshConfigParser.parse(file);
        } catch (IOException e) {
            throw new ClientException("读取 SSH 配置失败: " + file, e);
        }
    }
}
