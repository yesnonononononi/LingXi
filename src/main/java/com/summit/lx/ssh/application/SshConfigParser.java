package com.summit.lx.ssh.application;

import com.summit.lx.ssh.domain.model.SshConfigHost;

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
import java.util.regex.Pattern;

/**
 * OpenSSH client config 解析器：产出界面上可选的主机列表。
 *
 * <p>覆盖的语义只有主机发现需要的那部分：{@code Host} 块、{@code Include} 展开、注释与引号，
 * 以及 OpenSSH「首个取到的值生效」的取值规则。{@code Match} 块的条件离线求不了值，整块忽略。</p>
 */
public final class SshConfigParser {

    private static final int MAX_INCLUDE_DEPTH = 4;
    private static final int DEFAULT_PORT = 22;
    private static final List<String> GLOBAL_PATTERNS = List.of("*");
    private static final int MAX_PORT = 65535;

    private SshConfigParser() {
    }

    /**
     * 解析一个 config 文件，返回其中字面声明的 Host，顺序与文件一致。
     *
     * <p>通配模式（{@code Host *}、{@code Host web-?}）只贡献默认值，不作为可选项列出。</p>
     */
    public static List<SshConfigHost> parse(Path configFile) throws IOException {
        List<String> lines = expandIncludes(
                Files.readAllLines(configFile, StandardCharsets.UTF_8), configFile.getParent(), 0);
        return resolveHosts(lines);
    }

    /** 纯文本入口：不展开 Include，供不依赖文件系统的测试使用。 */
    static List<SshConfigHost> parseLines(List<String> lines) {
        return resolveHosts(lines);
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
    }

    private static final class BlockBuilder {
        private final List<String> patterns;
        private final Map<String, List<String>> options = new LinkedHashMap<>();

        private BlockBuilder(List<String> patterns) {
            this.patterns = patterns;
        }

        private void option(String key, String value) {
            options.computeIfAbsent(key, ignored -> new ArrayList<>()).add(value);
        }

        private Block build() {
            return new Block(patterns, options);
        }
    }

    private static List<SshConfigHost> resolveHosts(List<String> lines) {
        List<Block> blocks = parseBlocks(lines);
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        for (Block block : blocks) {
            for (String pattern : block.patterns()) {
                if (isLiteral(pattern)) {
                    aliases.add(pattern);
                }
            }
        }
        return aliases.stream().map(alias -> toHost(alias, blocks)).toList();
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

    private static SshConfigHost toHost(String alias, List<Block> blocks) {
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
            if (port == null) {
                port = parsePort(alias, block.first("port"));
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
                port == null ? DEFAULT_PORT : port,
                List.copyOf(identityFiles),
                proxyJump);
    }

    private static Integer parsePort(String alias, String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        int port;
        try {
            port = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("SSH 配置 Host " + alias + " 的 Port 不是数字: " + raw, e);
        }
        if (port < 1 || port > MAX_PORT) {
            throw new IllegalArgumentException("SSH 配置 Host " + alias + " 的 Port 超出范围: " + raw);
        }
        return port;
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

    /** 把 {@code Include} 指向的文件内容就地摊平到行序列里，可递归。 */
    private static List<String> expandIncludes(List<String> lines, Path baseDir, int depth) throws IOException {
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
                for (Path included : resolveInclude(baseDir, raw)) {
                    expanded.addAll(expandIncludes(
                            Files.readAllLines(included, StandardCharsets.UTF_8), included.getParent(), depth + 1));
                }
            }
        }
        return expanded;
    }

    /** Include 目标按配置文件所在目录解析；带通配符时按文件名匹配并按字典序返回。 */
    private static List<Path> resolveInclude(Path baseDir, String raw) throws IOException {
        // 通配符只出现在文件名部分：先按路径分隔符手拆，拿含 * 的字符串直接 resolve 会被 JDK 拒绝
        String expanded = SshPaths.expandHome(raw);
        int slash = Math.max(expanded.lastIndexOf('/'), expanded.lastIndexOf('\\'));
        String dirPart = slash < 0 ? "" : expanded.substring(0, slash);
        String namePart = expanded.substring(slash + 1);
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
            stream.forEach(matched::add);
        }
        matched.sort(null);
        return matched;
    }
}
