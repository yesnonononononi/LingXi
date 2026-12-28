package com.summit.lx.acp.application;

import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpPeerRepository;
import com.summit.lx.shared.host.HostCommandResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 本机外部标准 ACP Agent 扫描器：沿当前进程 {@code PATH} 静态探测内置支持的编码 Agent CLI，
 * 并与已登记项去重比对，供设置页勾选添加。
 *
 * <p>扫描视野边界：解析依据是应用进程继承到的 {@code PATH}，不等同于用户登录 shell 的 PATH。
 * macOS 上从 Finder 启动时 {@code /opt/homebrew/bin}、nvm 目录都不在视野内，扫描会全空。
 * 这里刻意不做 {@code $SHELL -lc} 之类的 shell PATH 解析 —— 拉起 peer 时
 * {@code StdioAcpClient} 同样只继承进程 PATH，扫出来也拉不起来，属于假承诺。</p>
 */
@Component
public class LocalAcpAgentScanner {

    /** 回落拉起适配器所需的 Node 包执行器命令名。 */
    private static final String NPX_COMMAND = "npx";

    /** 单个内置外部 ACP Agent 的扫描规格。 */
    private record AgentSpec(
            String peerKey,
            List<String> aliasPeerKeys,
            String name,
            String nativeCommand,
            List<String> nativeArgs,
            String hostCliCommand,
            String adapterPackage
    ) {
        boolean isAdapterBacked() {
            return adapterPackage != null && !adapterPackage.isBlank();
        }
    }

    private static final List<AgentSpec> BUILTIN_SPECS = List.of(
            new AgentSpec(
                    "gemini-cli",
                    List.of("gemini"),
                    "Gemini CLI",
                    "gemini",
                    List.of("--experimental-acp"),
                    null,
                    null
            ),
            new AgentSpec(
                    "antigravity",
                    List.of(),
                    "Google Antigravity",
                    "agy",
                    List.of("acp"),
                    null,
                    null
            ),
            new AgentSpec(
                    "claude-code",
                    List.of("claude"),
                    "Claude Code",
                    "claude-agent-acp",
                    List.of(),
                    "claude",
                    "@agentclientprotocol/claude-agent-acp"
            ),
            new AgentSpec(
                    "codex",
                    List.of(),
                    "OpenAI Codex",
                    "codex-acp",
                    List.of(),
                    "codex",
                    "@agentclientprotocol/codex-acp"
            )
    );

    /**
     * 本机扫描候选结果。
     *
     * <p>展示文案归前端：能力描述按 {@code peerKey} 匹配前端语言预设，因此这里不含描述字段。</p>
     *
     * @param peerKey             内置规格唯一标识，前端据此匹配中英文预设描述
     * @param name                内置规格展示名
     * @param command             写入 peer 配置的启动命令
     * @param args                写入 peer 配置的启动参数
     * @param detected            本机是否具备拉起条件（宿主 CLI 与前置运行时齐备，或直接命中二进制）
     * @param alreadyAdded        登记册中是否已有等价 peer
     * @param commandPath         {@code command} 实际解析到的可执行文件路径；未解析到为 {@code null}
     * @param hostCliPath         适配器模式依赖的宿主 CLI 路径；非适配器、直接命中适配器或未安装为 {@code null}
     * @param missingPrerequisite 缺失的前置运行时命令名（如 {@code npx}）；无缺失为 {@code null}
     */
    public record DiscoveredPeer(
            String peerKey,
            String name,
            String command,
            List<String> args,
            boolean detected,
            boolean alreadyAdded,
            String commandPath,
            String hostCliPath,
            String missingPrerequisite
    ) {
    }

    private final AcpPeerRepository repository;
    private final HostCommandResolver commandResolver;

    @Autowired
    public LocalAcpAgentScanner(AcpPeerRepository repository) {
        this(repository, HostCommandResolver.ofProcess());
    }

    LocalAcpAgentScanner(AcpPeerRepository repository, HostCommandResolver commandResolver) {
        this.repository = repository;
        this.commandResolver = commandResolver;
    }

    /** 扫描本机内置支持的外部 ACP Agent，并标记哪些已在登记册中。 */
    public List<DiscoveredPeer> scan() {
        List<AcpPeer> existingPeers = repository.findAll();
        Optional<Path> npxPath = commandResolver.resolve(NPX_COMMAND);
        return BUILTIN_SPECS.stream()
                .map(spec -> evaluateSpec(spec, existingPeers, npxPath))
                .toList();
    }

    private DiscoveredPeer evaluateSpec(AgentSpec spec, List<AcpPeer> existingPeers, Optional<Path> npxPath) {
        boolean alreadyAdded = isAlreadyAdded(spec, existingPeers);
        Optional<Path> nativePath = commandResolver.resolve(spec.nativeCommand());
        if (!spec.isAdapterBacked() || nativePath.isPresent()) {
            // 原生模式与「直接命中适配器二进制」都不依赖宿主 CLI 与 npx，两个相关字段恒为 null。
            return new DiscoveredPeer(
                    spec.peerKey(),
                    spec.name(),
                    spec.nativeCommand(),
                    spec.nativeArgs(),
                    nativePath.isPresent(),
                    alreadyAdded,
                    pathText(nativePath),
                    null,
                    null
            );
        }
        // 适配器回落：宿主 CLI 已在位，经 npx 拉起官方适配器包。
        Optional<Path> hostCliPath = commandResolver.resolve(spec.hostCliCommand());
        boolean npxAvailable = npxPath.isPresent();
        return new DiscoveredPeer(
                spec.peerKey(),
                spec.name(),
                NPX_COMMAND,
                List.of("-y", spec.adapterPackage()),
                hostCliPath.isPresent() && npxAvailable,
                alreadyAdded,
                pathText(npxPath),
                pathText(hostCliPath),
                hostCliPath.isPresent() && !npxAvailable ? NPX_COMMAND : null
        );
    }

    private static String pathText(Optional<Path> path) {
        return path.map(Path::toString).orElse(null);
    }

    private static boolean isAlreadyAdded(AgentSpec spec, List<AcpPeer> existingPeers) {
        for (AcpPeer peer : existingPeers) {
            String key = AcpPeer.normalizePeerKey(peer.getPeerKey());
            if (spec.peerKey().equals(key) || spec.aliasPeerKeys().contains(key)) {
                return true;
            }
            String cmdBase = HostCommandResolver.normalizedCommandBase(peer.getCommand());
            if (spec.nativeCommand().equals(cmdBase)) {
                return true;
            }
            if (spec.isAdapterBacked() && containsAdapterArg(peer.safeArgs(), spec.nativeCommand())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAdapterArg(List<String> args, String adapterName) {
        for (String arg : args) {
            if (arg != null && arg.toLowerCase(Locale.ROOT).contains(adapterName)) {
                return true;
            }
        }
        return false;
    }
}
