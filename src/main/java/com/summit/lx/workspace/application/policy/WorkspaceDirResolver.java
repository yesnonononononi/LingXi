package com.summit.lx.workspace.application.policy;

import com.summit.lx.shared.exception.ClientException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * 工作空间宿主目录的解析与校验。
 *
 * <p>宿主目录属于<b>后端那台机器</b>：客户端送来的字符串必须在这里被解析成后端视角的规范绝对路径，
 * 否则就会把客户端本机路径静默登记下来，直到执行或预览时才炸 —— 后端跑在另一台机器时这是常态。</p>
 *
 * <p>只接受绝对路径与 {@code ~}（后端用户主目录）。相对路径一律拒绝：它的基点只能是进程启动目录，
 * 那个值随部署方式漂移，不能当作落库事实。落库前统一 {@code toRealPath()}，
 * 让 {@code ../}、符号链接、Windows 短名不会留下同一目录的多种写法。</p>
 */
public final class WorkspaceDirResolver {

    private WorkspaceDirResolver() {
    }

    /**
     * 解析一个必须已存在的宿主目录。
     *
     * @param input 用户输入的目录（绝对路径或 {@code ~} 开头）
     * @return 归一化后的绝对路径，用于落库
     * @throws ClientException 路径为空、不是绝对路径、后端看不到该目录或无法访问
     */
    public static String resolveExisting(String input) {
        String trimmed = input == null ? "" : input.trim();
        if (trimmed.isEmpty()) {
            throw new ClientException("项目路径不能为空");
        }
        String expanded = expandHome(trimmed);
        Path path = pathOf(expanded, trimmed);
        if (!path.isAbsolute()) {
            throw new ClientException("项目路径必须是绝对路径：" + trimmed
                    + "（目录位于后端所在机器，可用 ~ 表示后端用户主目录）");
        }
        if (!Files.isDirectory(path)) {
            throw new ClientException("后端看不到该目录：" + expanded
                    + "。若后端运行在另一台机器上，请选择那台机器上的目录。");
        }
        try {
            return path.toRealPath().toString();
        } catch (IOException error) {
            throw new ClientException("无法访问该目录：" + expanded);
        }
    }

    /**
     * 解析一个可选的宿主目录：为空或空白返回 {@code null}，否则校验目录存在并返回规范绝对路径。
     */
    public static String resolveOptionalExisting(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        return resolveExisting(input);
    }

    /**
     * 归一化一个路径用于比较，不要求目录存在（历史记录可能已被删除）。
     *
     * @return 归一化路径；输入为空或非法时为 {@code null}
     */
    public static Path normalize(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        try {
            return Path.of(expandHome(input.trim())).normalize();
        } catch (InvalidPathException error) {
            return null;
        }
    }

    /**
     * 归一化为可落库/查询的字符串形式（不要求目录当前仍在磁盘上）。
     *
     * @return 归一化后的路径字符串；输入为空或非法时返回 {@code null}
     */
    public static String normalizeString(String input) {
        Path normalized = normalize(input);
        return normalized == null ? null : normalized.toString();
    }

    /**
     * 生成草稿会话去重键：{@code cwd:none} 或 {@code cwd:<sha256前32位>}。
     *
     * <p><b>前缀 {@code cwd:} 是历史命名</b>：值取的是会话<b>逻辑归属的项目目录</b>，
     * 不是物理工作目录 —— 同一项目的不同工作树会话必须共用同一条待发草稿。
     * 前缀保持不变是因为它已写进历史数据，改它等于让存量草稿键全部失配。</p>
     *
     * <p>Windows 平台不区分路径大小写，哈希前统一小写以避免同目录生成两个草稿键。</p>
     *
     * @param dir 逻辑归属的项目目录；为空时取 {@code cwd:none} 哨兵
     */
    public static String draftKeyForDir(String dir) {
        String normalized = normalizeString(dir);
        if (normalized == null) {
            return "cwd:none";
        }
        String canonical = isWindows() ? normalized.toLowerCase(java.util.Locale.ROOT) : normalized;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(36);
            hex.append("cwd:");
            for (int i = 0; i < 16; i++) {
                hex.append(Character.forDigit((digest[i] >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    /**
     * 两个宿主目录是否指向同一位置。
     *
     * <p>比较交给 {@link Path#equals}：Windows 上它本就忽略大小写，Linux 上保持敏感，
     * 这正是"按平台语义比较路径"想要的，不必自己写平台分支。</p>
     */
    public static boolean samePath(Path requested, String stored) {
        Path candidate = normalize(stored);
        return requested != null && candidate != null && requested.equals(candidate);
    }

    private static Path pathOf(String expanded, String original) {
        try {
            return Path.of(expanded);
        } catch (InvalidPathException error) {
            throw new ClientException("项目路径不合法：" + original);
        }
    }

    /** 展开 {@code ~} / {@code ~/x}；{@code ~user} 不支持，留给后续"必须是绝对路径"的拒绝。 */
    private static String expandHome(String value) {
        if (!value.startsWith("~")) {
            return value;
        }
        String home = System.getProperty("user.home", "");
        if (home.isBlank()) {
            return value;
        }
        if (value.length() == 1) {
            return home;
        }
        char next = value.charAt(1);
        return next == '/' || next == '\\' ? home + value.substring(1) : value;
    }
}
