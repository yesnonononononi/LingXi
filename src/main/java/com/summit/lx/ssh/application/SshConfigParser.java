package com.summit.lx.ssh.application;

import com.summit.lx.ssh.domain.model.SshConfigHost;
import com.summit.lx.ssh.domain.model.SshPort;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * OpenSSH client config 解析器：产出界面上可选的主机列表。
 *
 * <p>覆盖的语义只有主机发现需要的那部分：{@code Host} 块、{@code Include} 展开、注释与引号，
 * 以及 OpenSSH「首个取到的值生效」的取值规则。{@code Match} 块的条件离线求不了值，整块忽略。</p>
 *
 * <p>与 OpenSSH 有两处已知差异：{@code Include} 的相对路径按被解析文件所在目录展开（对缺省的
 * {@code ~/.ssh/config} 与 OpenSSH 等价，显式指定别的 config 路径时则不同）；Include 的通配符只支持
 * 文件名部分，目录级通配会被跳过并记入告警。</p>
 */
public final class SshConfigParser {

    private static final int MAX_INCLUDE_DEPTH = 4;
    private static final List<String> GLOBAL_PATTERNS = List.of("*");

    private SshConfigParser() {
    }

    /**
     * 解析结果：可选主机 + 被跳过项的告警 + 被跳过别名及原因。
     *
     * <p>某台主机的写法自相矛盾（如 Port 不是数字）只跳过那一台，不能让整份清单失效 ——
     * OpenSSH 里坏配置也只影响用到它的那次连接；同时保留别名原因供探测时报错，避免降级成裸主机名。</p>
     */
    public record Parsed(List<SshConfigHost> hosts, List<String> warnings, Map<String, String> skippedHosts) {

        /** 按别名（忽略大小写）查找被跳过原因。 */
        public Optional<String> skippedReason(String alias) {
            for (Map.Entry<String, String> entry : skippedHosts.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(alias)) {
                    return Optional.of(entry.getValue());
                }
            }
            return Optional.empty();
        }
    }

    /** 解析一个 config 文件，返回其中字面声明的 Host，顺序与文件一致。 */
    public static Parsed parse(Path configFile) throws IOException {
        Set<String> warnings = new LinkedHashSet<>();
        Map<String, String> skippedHosts = new LinkedHashMap<>();
        List<String> lines = expandIncludes(readLines(configFile), configFile.getParent(), 0, warnings);
        return new Parsed(resolveHosts(lines, warnings, skippedHosts), List.copyOf(warnings), Map.copyOf(skippedHosts));
    }

    /** 纯文本入口：不展开 Include，供不依赖文件系统的测试使用。 */
    static Parsed parseLines(List<String> lines) {
        Set<String> warnings = new LinkedHashSet<>();
        Map<String, String> skippedHosts = new LinkedHashMap<>();
        return new Parsed(resolveHosts(lines, warnings, skippedHosts), List.copyOf(warnings), Map.copyOf(skippedHosts));
    }

    /** 一个 Host 块：patterns 是 Host 行上的模式表，options 是块内的原始键值。 */
    private record Block(List<String> patterns, Map<String, List<String>> options) {

        String first(String key) {
            List<String> values = options.get(key);
            return values == null || values.isEmpty() ? null : values.get(0);
        }

        List<String> all(String key) {
            return options.getOrDefault(key, List.of());
        }

        boolean hasLiteral(String alias) {
            for (String pattern : patterns) {
                if (isLiteral(pattern) && pattern.equalsIgnoreCase(alias)) {
                    return true;
                }
            }
            return false;
        }

        String label() {
            return "Host " + String.join(" ", patterns);
        }
    }

    private static final class BlockBuilder {
        private final List<String> patterns;
        private final Map<String, List<String>> options = new LinkedHashMap<>();

        private BlockBuilder(List<String> patterns) {
            this.patterns = patterns;
        }

        private void option(String key, String value) {
            if (value.isEmpty()) {
                // 只有关键字没有值的行（如单独一行 User）不构成配置项，不能当成「值是空串」
                return;
            }
            options.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value);
        }

        private Block build() {
            return new Block(patterns, options);
        }
    }

    private static List<SshConfigHost> resolveHosts(List<String> lines, Set<String> warnings,
                                                    Map<String, String> skippedHosts) {
        List<Block> blocks = parseBlocks(lines);
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        for (Block block : blocks) {
            for (String pattern : block.patterns()) {
                if (isLiteral(pattern)) {
                    aliases.add(pattern);
                }
            }
        }
        List<SshConfigHost> hosts = new ArrayList<>();
        for (String alias : aliases) {
            SshConfigHost host = toHost(alias, blocks, warnings, skippedHosts);
            if (host != null) {
                hosts.add(host);
            }
        }
        return hosts;
    }

    private static List<Block> parseBlocks(List<String> lines) {
        List<Block> blocks = new ArrayList<>();
        // 首个 Host 之前的孤立选项与 Host * 等价：对所有主机生效
        BlockBuilder current = new BlockBuilder(GLOBAL_PATTERNS);
        for (String raw : lines) {
            String line = stripComment(raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            String keyword = keyword(line);
            String value = value(line);
            if ("host".equals(keyword)) {
                blocks.add(current.build());
                current = new BlockBuilder(splitTokens(value));
            } else if ("match".equals(keyword)) {
                // Match 的条件离线求不了值：给它一张永不匹配的模式表，块内选项自然被丢弃
                blocks.add(current.build());
                current = new BlockBuilder(List.of());
            } else {
                current.option(keyword, value);
            }
        }
        blocks.add(current.build());
        return blocks;
    }

    /** 返回 {@code null} 表示这台主机因配置自相矛盾被跳过，原因已写进 {@code warnings} 与 {@code skippedHosts}。 */
    private static SshConfigHost toHost(String alias, List<Block> blocks, Set<String> warnings,
                                        Map<String, String> skippedHosts) {
        String hostName = null;
        String user = null;
        String proxyJump = null;
        Integer port = null;
        List<String> identityFiles = new ArrayList<>();
        for (Block block : blocks) {
            if (!matches(block.patterns(), alias)) {
                continue;
            }
            if (hostName == null) {
                hostName = block.first("hostname");
            }
            if (user == null) {
                user = block.first("user");
            }
            if (proxyJump == null) {
                proxyJump = block.first("proxyjump");
            }
            // 字面块内的 Port 全部校验；通配块仅在尚未确定生效 Port 时校验，避免末尾 Host * 坏配置牵连已显式配端口的主机
            boolean literalBlock = block.hasLiteral(alias);
            if (port == null || literalBlock) {
                for (String rawPort : block.all("port")) {
                    int parsed;
                    try {
                        String subject = literalBlock ? "Host " + alias : block.label();
                        parsed = SshPort.parse(rawPort, subject);
                    } catch (IllegalArgumentException e) {
                        String suffix = literalBlock ? "，该主机已跳过" : "，相关主机已跳过";
                        warnings.add(e.getMessage() + suffix);
                        skippedHosts.put(alias, e.getMessage());
                        return null;
                    }
                    if (port == null) {
                        port = parsed;
                    }
                }
            }
            // 私钥是叠加的：OpenSSH 会按顺序尝试所有 IdentityFile
            for (String identityFile : block.all("identityfile")) {
                if (!identityFiles.contains(identityFile)) {
                    identityFiles.add(identityFile);
                }
            }
        }
        return new SshConfigHost(
                alias,
                hostName == null ? alias : hostName,
                user,
                port == null ? SshPort.DEFAULT : port,
                List.copyOf(identityFiles),
                proxyJump);
    }

    /** 字面模式：没有通配符、不是否定项，才能当可选的 Host 列出来。 */
    private static boolean isLiteral(String pattern) {
        return !pattern.isEmpty()
                && pattern.charAt(0) != '!'
                && pattern.indexOf('*') < 0
                && pattern.indexOf('?') < 0;
    }

    /** OpenSSH 模式表判据：命中任一正向模式，且没命中任何否定模式。 */
    private static boolean matches(List<String> patterns, String host) {
        boolean matched = false;
        for (String pattern : patterns) {
            boolean negated = pattern.startsWith("!");
            String bare = negated ? pattern.substring(1) : pattern;
            if (!globMatch(bare, host)) {
                continue;
            }
            if (negated) {
                return false;
            }
            matched = true;
        }
        return matched;
    }

    private static boolean globMatch(String pattern, String text) {
        StringBuilder regex = new StringBuilder();
        for (char c : pattern.toCharArray()) {
            switch (c) {
                case '*' -> regex.append(".*");
                case '?' -> regex.append('.');
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL)
                .matcher(text)
                .matches();
    }

    /** 去掉注释：双引号里的 {@code #} 不算注释。 */
    private static String stripComment(String line) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == '#' && !quoted) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    /** 关键字与值之间的分隔：第一个空白或 {@code =}（OpenSSH 两种写法都认）。 */
    private static int splitIndex(String line) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c) || c == '=') {
                return i;
            }
        }
        return -1;
    }

    private static String keyword(String line) {
        int index = splitIndex(line);
        String key = index < 0 ? line : line.substring(0, index);
        return key.toLowerCase(Locale.ROOT);
    }

    private static String value(String line) {
        int index = splitIndex(line);
        if (index < 0) {
            return "";
        }
        String rest = line.substring(index).strip();
        if (rest.startsWith("=")) {
            rest = rest.substring(1).strip();
        }
        return unquote(rest);
    }

    private static String unquote(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static List<String> splitTokens(String value) {
        return value.isEmpty() ? List.of() : List.of(value.split("\\s+"));
    }

    /** Windows 记事本会给首行带上 BOM；不剥掉的话首行的 Host / Include 会被当成别的东西。 */
    private static List<String> readLines(Path file) throws IOException {
        List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
        if (!lines.isEmpty() && lines.get(0).startsWith("\uFEFF")) {
            lines.set(0, lines.get(0).substring(1));
        }
        return lines;
    }

    /** 把 {@code Include} 指向的文件内容就地摊平到行序列里，可递归。 */
    private static List<String> expandIncludes(List<String> lines, Path baseDir, int depth,
                                               Set<String> warnings) throws IOException {
        if (depth > MAX_INCLUDE_DEPTH) {
            return lines;
        }
        List<String> expanded = new ArrayList<>();
        for (String line : lines) {
            String stripped = stripComment(line).trim();
            if (stripped.isEmpty() || !"include".equals(keyword(stripped))) {
                expanded.add(line);
                continue;
            }
            for (String raw : splitTokens(value(stripped))) {
                List<Path> included;
                try {
                    included = resolveInclude(baseDir, raw);
                } catch (IllegalArgumentException e) {
                    warnings.add(e.getMessage());
                    continue;
                }
                for (Path file : included) {
                    expanded.addAll(expandIncludes(readLines(file), file.getParent(), depth + 1, warnings));
                }
            }
        }
        return expanded;
    }

    /**
     * Include 目标的落点：相对路径按配置文件所在目录解析；带通配符时按文件名匹配、结果按字典序。
     * 目录部分含通配符的情形超出本解析器范围，抛 {@link IllegalArgumentException} 由上层记告警。
     */
    private static List<Path> resolveInclude(Path baseDir, String raw) throws IOException {
        String expanded = SshPaths.expandHome(raw);
        int slash = Math.max(expanded.lastIndexOf('/'), expanded.lastIndexOf('\\'));
        // 保留末尾分隔符，避免 /foo.conf 或 C:\foo.conf 丢失根路径
        String dirPart = slash < 0 ? "" : expanded.substring(0, slash + 1);
        String namePart = expanded.substring(slash + 1);
        if (dirPart.indexOf('*') >= 0 || dirPart.indexOf('?') >= 0) {
            throw new IllegalArgumentException("Include 暂不支持目录级通配，已跳过: " + raw);
        }
        Path dir = (baseDir == null ? Path.of("") : baseDir).resolve(dirPart).normalize();
        if (namePart.indexOf('*') < 0 && namePart.indexOf('?') < 0) {
            Path file = dir.resolve(namePart);
            return Files.isRegularFile(file) ? List.of(file) : List.of();
        }
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> matched = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, namePart)) {
            for (Path entry : stream) {
                if (Files.isRegularFile(entry)) {
                    matched.add(entry);
                }
            }
        }
        matched.sort(null);
        return matched;
    }
}
