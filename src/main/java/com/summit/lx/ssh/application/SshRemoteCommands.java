package com.summit.lx.ssh.application;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 远端命令原语：部署所需的每一条 shell 都从这里取，拼装口径只此一处。
 *
 * <p>安装根固定在 {@code $HOME/.lingxi-remote/<profile>}，同机多实例互不干扰。
 * 进程用 {@code nohup ... </dev/null >> log 2>&1 &} 拉起：SSH exec 通道关闭时
 * 不关 stdin 的进程会挂住，忽略 HUP 才能活过这次连接。</p>
 */
public final class SshRemoteCommands {

    private static final String ROOT_PREFIX = "\"$HOME/.lingxi-remote/";
    private static final String ROOT_SUFFIX = "\"";
    private static final Pattern PROFILE = Pattern.compile("[a-zA-Z0-9._-]{1,32}");
    private static final Pattern SAFE_FILE = Pattern.compile("[a-zA-Z0-9._-]+");
    private static final Pattern BACKUP_STAMP = Pattern.compile("[0-9-]{8,32}");

    private SshRemoteCommands() {
    }

    /** 校验 profile 只含安全字符；它直接进远端路径，不能带分隔符或引号。 */
    public static String normalizeProfile(String profile) {
        if (profile == null || profile.isBlank()) {
            return "default";
        }
        String trimmed = profile.trim();
        if (!PROFILE.matcher(trimmed).matches() || trimmed.equals(".") || trimmed.equals("..")) {
            throw new IllegalArgumentException("profile 只能由字母、数字、点、下划线与连字符组成，且不超过 32 个字符");
        }
        return trimmed;
    }

    /** 给人看的安装根路径（如 {@code $HOME/.lingxi-remote/default}）。 */
    public static String remoteRoot(String profile) {
        return "$HOME/.lingxi-remote/" + profile;
    }

    /** 远端 shell 里引用安装根的表达式（带引号，兼容 HOME 含空格）。 */
    static String rootExpression(String profile) {
        return ROOT_PREFIX + profile + ROOT_SUFFIX;
    }

    /** 平台探测：只读，不改远端任何东西。 */
    public static String probe() {
        return RemotePlatformProbe.COMMAND;
    }

    /** 建安装根并把权限收紧到 0700，再建 app / logs 子目录。 */
    public static String prepareRoot(String profile) {
        String root = rootExpression(profile);
        return "umask 077 && mkdir -p " + root + " && chmod 700 " + root
                + " && mkdir -p " + root + "/app " + root + "/logs";
    }

    /** 把命令包进 POSIX {@code sh -c}，避免远端登录 shell 为 fish/csh 等时语法报错。 */
    public static String wrapPosix(String command) {
        return "sh -c " + shellQuote(command);
    }

    /**
     * 先解压到独立暂存目录，确认目标层目录完整后再替换旧目录并清理暂存目录，避免旧依赖 jar 残留。
     */
    public static String replaceLayerFromStdin(String profile, String layer) {
        if (!"app".equals(layer) && !"runtime".equals(layer)) {
            throw new IllegalArgumentException("layer 只能是 app 或 runtime");
        }
        String root = rootExpression(profile);
        String target = root + "/" + layer;
        return "tmp=" + root + "/.incoming-" + layer
                + " && rm -rf \"$tmp\" && mkdir -p \"$tmp\""
                + " && tar -xzf - -C \"$tmp\""
                + " && test -d \"$tmp/" + layer + "\""
                + " && rm -rf " + target
                + " && mv \"$tmp/" + layer + "\" " + target
                + " && rm -rf \"$tmp\"";
    }

    /** 把 stdin 原子写进远端某个相对安装根的文件（清单、版本标记都用它）。 */
    public static String writeFile(String profile, String relativePath) {
        requireSafeFile(relativePath);
        String target = rootExpression(profile) + "/" + relativePath;
        String tmp = target + ".tmp";
        return "cat > " + tmp + " && mv -f " + tmp + " " + target;
    }

    /** 检查远端 {@code config/} 下是否已存在任一受管配置文件，输出 {@code present} 或 {@code empty}。 */
    public static String hasRemoteConfig(String profile, List<String> managedFiles) {
        String configDir = rootExpression(profile) + "/config";
        StringBuilder command = new StringBuilder("found=empty");
        for (String file : managedFiles) {
            requireSafeFile(file);
            command.append("; if [ -f ").append(configDir).append('/').append(file).append(" ]; then found=present; fi");
        }
        return command.append("; echo \"$found\"").toString();
    }

    /** 读取远端 {@code config/} 下的单个受管配置文件；不存在时输出为空。 */
    public static String readRemoteConfigFile(String profile, String fileName) {
        requireSafeFile(fileName);
        return "cat " + rootExpression(profile) + "/config/" + fileName + " 2>/dev/null || true";
    }

    /**
     * 备份远端现有受管配置至 {@code config/.backup/sync-<stamp>}（仅属主可访问），
     * 并只保留最近 3 份 {@code sync-*} 备份，最后输出备份目录路径。
     */
    public static String backupRemoteConfig(String profile, String stamp, List<String> managedFiles) {
        if (stamp == null || !BACKUP_STAMP.matcher(stamp).matches()) {
            throw new IllegalArgumentException("非法备份时间戳: " + stamp);
        }
        String configDir = rootExpression(profile) + "/config";
        String backupRoot = configDir + "/.backup";
        String target = backupRoot + "/sync-" + stamp;
        StringBuilder command = new StringBuilder("umask 077 && mkdir -p ")
                .append(target)
                .append(" && chmod 700 ")
                .append(backupRoot)
                .append(' ')
                .append(target);
        for (String file : managedFiles) {
            requireSafeFile(file);
            command.append(" && (if [ -f ").append(configDir).append('/').append(file)
                    .append(" ]; then cp ").append(configDir).append('/').append(file)
                    .append(' ').append(target).append('/').append(file).append("; fi)");
        }
        command.append(" && (cd ").append(backupRoot)
                .append(" && ls -1dt sync-* 2>/dev/null | tail -n +4 | xargs -r rm -rf)")
                .append(" && echo ").append(target);
        return command.toString();
    }

    /** 把 stdin 送来的受管配置 {@code tar.gz} 解压到远端 {@code config/}（目录强制 0700）。 */
    public static String unpackConfigFromStdin(String profile) {
        String configDir = rootExpression(profile) + "/config";
        return "umask 077 && mkdir -p " + configDir + " && chmod 700 " + configDir
                + " && tar -xzf - -C " + configDir;
    }

    private static void requireSafeFile(String relativePath) {
        if (relativePath == null || !SAFE_FILE.matcher(relativePath).matches()
                || relativePath.equals(".") || relativePath.equals("..")) {
            throw new IllegalArgumentException("非法远端文件名: " + relativePath);
        }
    }

    /** 读远端 manifest.json；不存在时输出为空而不是报错。 */
    public static String readManifest(String profile) {
        return "cat " + rootExpression(profile) + "/manifest.json 2>/dev/null || true";
    }

    /**
     * 后端是否在跑。
     *
     * <p>判据是 pid 文件里的进程还活着（{@code kill -0}）。会输出一行 {@code running} 或 {@code stopped}。</p>
     */
    public static String processState(String profile) {
        String base = rootExpression(profile);
        return "pidfile=" + base + "/backend.pid; pid=$(cat \"$pidfile\" 2>/dev/null || true);"
                + " if [ -n \"$pid\" ] && kill -0 \"$pid\" 2>/dev/null; then echo running; else echo stopped; fi";
    }

    /** 优雅停机：同时清理 pid 文件与同 profile 无 pid 文件的残留 Java 进程，SIGTERM 等最多 10 秒，仍在就 SIGKILL，最后清掉 pid 文件。 */
    public static String stop(String profile) {
        String base = rootExpression(profile);
        return "pidfile=" + base + "/backend.pid; pid=$(cat \"$pidfile\" 2>/dev/null || true);"
                + " orphans=$( (ps -eo pid,args 2>/dev/null || ps -o pid,args 2>/dev/null)"
                + " | LX_ROOT=" + base
                + " awk '($2 ~ /(^|\\/)java$/) && index(\" \" $0 \" \", \" --lingxi.home=\" ENVIRON[\"LX_ROOT\"] \" \") > 0 { print $1 }' 2>/dev/null || true);"
                + " pids=$(printf '%s\\n%s\\n' \"$pid\" \"$orphans\" | awk '/^[0-9]+$/ && !seen[$0]++' 2>/dev/null || printf '%s' \"$pid\");"
                + " for p in $pids; do"
                + " if kill -0 \"$p\" 2>/dev/null; then kill -TERM \"$p\" 2>/dev/null || true;"
                + " i=0; while kill -0 \"$p\" 2>/dev/null && [ $i -lt 50 ]; do sleep 0.2; i=$((i+1)); done;"
                + " kill -KILL \"$p\" 2>/dev/null || true; fi; done;"
                + " rm -f \"$pidfile\"; echo stopped";
    }

    /**
     * 在远端后台拉起后端。
     *
     * @param profile    安装根下的实例名
     * @param javaCommand {@code java} 或安装根里的运行时（相对安装根执行）
     * @param jvmArgs    清单里的 JVM 参数
     * @param port       后端在该机回环上的监听端口
     */
    public static String start(String profile, String javaCommand, List<String> jvmArgs, int port) {
        String root = rootExpression(profile);
        StringBuilder command = new StringBuilder("cd ").append(root)
                .append(" && nohup ").append(javaCommand);
        for (String arg : jvmArgs) {
            command.append(' ').append(shellQuote(arg));
        }
        command.append(" -Duser.dir=").append(root)
                .append(" -jar app/app.jar")
                // 只绑回环：远端后端不经 SSH 隧道不对外开放
                .append(" --server.address=127.0.0.1")
                .append(" --server.port=").append(port)
                .append(" --lingxi.home=").append(root)
                .append(" --spring.profiles.active=prod")
                .append(" </dev/null >> ").append(root).append("/logs/backend-stdout.log 2>&1 &")
                .append(" echo $! > ").append(root).append("/backend.pid");
        return command.toString();
    }

    /** 远端启动期一次性接入码；文件不存在时输出为空。 */
    public static String readBootstrapCode(String profile) {
        return "cat " + rootExpression(profile) + "/remote/bootstrap-code 2>/dev/null || true";
    }

    /** 后端日志尾巴，用于启动失败时给出真实原因。 */
    public static String tailLog(String profile) {
        return "tail -n 40 " + rootExpression(profile) + "/logs/backend-stdout.log 2>/dev/null || true";
    }

    /** 单引号包裹一段文本，避免路径里的空格与元字符被 shell 解释。 */
    static String shellQuote(String raw) {
        return "'" + raw.replace("'", "'\\''") + "'";
    }
}
