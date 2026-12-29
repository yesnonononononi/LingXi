package com.summit.lx.git.domain.model;

import com.summit.lx.shared.exception.ClientException;

import java.util.regex.Pattern;

/**
 * git 引用名的取值校验。
 *
 * <p>所有引用名都会作为 argv 传给 git，以 {@code -} 开头的取值会被 git 当成选项解析，
 * 因此在这里一次性挡住：分支名只允许常见安全字符，stash 引用必须是 {@code stash@{数字}}，
 * 提交号必须是十六进制。</p>
 */
public final class GitRefNames {

    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9._/-]+$");
    private static final Pattern REF = Pattern.compile("^[A-Za-z0-9._/~^@{}-]+$");
    private static final Pattern STASH_REF = Pattern.compile("^stash@\\{\\d+}$");
    private static final Pattern COMMIT = Pattern.compile("^[0-9a-fA-F]{4,40}$");

    private GitRefNames() {
    }

    /**
     * 校验分支名。
     *
     * @param name 调用方传入的分支名
     * @return 去空白后的分支名
     * @throws ClientException 为空或含不安全字符
     */
    public static String requireBranch(String name) {
        String value = requireSafeName(name, "分支名");
        if (value.contains("..") || value.endsWith("/") || value.endsWith(".lock")) {
            throw new ClientException("分支名不合法: " + name);
        }
        return value;
    }

    /**
     * 校验远端名。
     *
     * @param name 调用方传入的远端名
     * @return 去空白后的远端名
     * @throws ClientException 为空或含不安全字符
     */
    public static String requireRemote(String name) {
        return requireSafeName(name, "远端名");
    }

    /**
     * 校验可作为起点或游标的引用（分支、标签、提交号、{@code HEAD~1} 等）。
     *
     * @param ref 调用方传入的引用
     * @return 去空白后的引用
     * @throws ClientException 为空或以 {@code -} 开头或含不安全字符
     */
    public static String requireRef(String ref) {
        if (ref == null || ref.isBlank()) {
            throw new ClientException("引用不能为空");
        }
        String value = ref.trim();
        if (value.startsWith("-") || value.contains("..") || !REF.matcher(value).matches()) {
            throw new ClientException("引用不合法: " + ref);
        }
        return value;
    }

    /**
     * 校验 stash 引用。
     *
     * @param ref 调用方传入的 stash 引用
     * @return 去空白后的引用
     * @throws ClientException 不是 {@code stash@{数字}} 形态
     */
    public static String requireStashRef(String ref) {
        if (ref == null || !STASH_REF.matcher(ref.trim()).matches()) {
            throw new ClientException("stash 引用不合法: " + ref);
        }
        return ref.trim();
    }

    /**
     * 校验提交号。
     *
     * @param sha 调用方传入的提交号
     * @return 去空白后的提交号
     * @throws ClientException 不是 4–40 位十六进制
     */
    public static String requireCommit(String sha) {
        if (sha == null || !COMMIT.matcher(sha.trim()).matches()) {
            throw new ClientException("提交号不合法: " + sha);
        }
        return sha.trim();
    }

    private static String requireSafeName(String name, String what) {
        if (name == null || name.isBlank()) {
            throw new ClientException(what + "不能为空");
        }
        String value = name.trim();
        if (value.startsWith("-") || !SAFE_NAME.matcher(value).matches()) {
            throw new ClientException(what + "不合法: " + name);
        }
        return value;
    }
}
