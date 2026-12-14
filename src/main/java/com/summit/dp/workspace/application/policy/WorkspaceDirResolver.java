package com.summit.dp.workspace.application.policy;

import com.summit.dp.shared.exception.ClientException;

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
