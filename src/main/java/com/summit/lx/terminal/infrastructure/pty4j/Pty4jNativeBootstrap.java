package com.summit.lx.terminal.infrastructure.pty4j;

import com.pty4j.util.PtyUtil;
import com.summit.lx.terminal.application.TerminalProperties;
import com.sun.jna.Platform;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code pty4j} 原生库幂等解包与路径绑定。
 *
 * <p>桌面端以 Spring Boot Fat JAR 形态运行时，嵌套 JAR 中的动态库无法被部分平台的 JNA
 * 或外部辅助进程直接寻址。此类在首次拉起终端前将当前 OS/架构所需的原生文件解包至
 * {@code lingxi.terminal.native-directory}，并通过 {@code pty4j.preferred.native.folder}
 * 指向该根目录（若外部已显式指定该系统属性，则尊重外部配置不覆盖）。</p>
 */
@Slf4j
@Component
public class Pty4jNativeBootstrap {

    private static final String RESOURCE_PREFIX = "resources/com/pty4j/native/";
    private static final String PTY4J_TMPDIR_PROPERTY = "pty4j.tmpdir";
    private static final String NATIVE_BUNDLE_VERSION = "0.13.13";

    /** 各 OS/架构在 pty4j 0.13.13 JAR 内的精确原生文件清单。 */
    private static final Map<String, List<String>> NATIVE_FILES = Map.ofEntries(
            Map.entry("win/x86-64", List.of(
                    "winpty-agent.exe", "conpty.dll", "OpenConsole.exe",
                    "win-helper.dll", "cyglaunch.exe", "winpty.dll")),
            Map.entry("win/aarch64", List.of(
                    "winpty-agent.exe", "conpty.dll", "OpenConsole.exe",
                    "win-helper.dll", "winpty.dll")),
            Map.entry("win/x86", List.of(
                    "winpty-agent.exe", "winpty.dll")),
            Map.entry("darwin", List.of(
                    "libpty.dylib", "pty4j-unix-spawn-helper")),
            Map.entry("linux/x86-64", List.of("libpty.so")),
            Map.entry("linux/aarch64", List.of("libpty.so")),
            Map.entry("linux/x86", List.of("libpty.so")),
            Map.entry("linux/arm", List.of("libpty.so")),
            Map.entry("linux/mips64el", List.of("libpty.so")),
            Map.entry("linux/ppc64le", List.of("libpty.so")),
            Map.entry("linux/riscv64", List.of("libpty.so")),
            Map.entry("freebsd/x86", List.of("libpty.so")),
            Map.entry("freebsd/x86-64", List.of("libpty.so"))
    );

    private static final Set<String> EXECUTABLE_FILES = Set.of(
            "pty4j-unix-spawn-helper", "libpty.so", "libpty.dylib");

    private final TerminalProperties properties;
    private final AtomicBoolean initialized = new AtomicBoolean(false);

    public Pty4jNativeBootstrap(TerminalProperties properties) {
        this.properties = properties;
    }

    /**
     * 确保当前进程的 {@code pty4j} 原生库已就绪（幂等）。
     *
     * @throws IOException 解包写入失败
     */
    public synchronized void ensureReady() throws IOException {
        if (initialized.get()) {
            return;
        }
        String externalPreferred = System.getProperty(PtyUtil.PREFERRED_NATIVE_FOLDER_KEY);
        if (externalPreferred != null && !externalPreferred.isBlank()) {
            initialized.set(true);
            return;
        }

        Path nativeRoot = properties.nativeDirectory();
        Path tmpDir = nativeRoot.resolve("tmp");
        Files.createDirectories(tmpDir);
        if (System.getProperty(PTY4J_TMPDIR_PROPERTY) == null) {
            System.setProperty(PTY4J_TMPDIR_PROPERTY, tmpDir.toString());
        }

        String subPath = resolveOsArchSubPath();
        List<String> files = NATIVE_FILES.get(subPath);
        if (files == null || files.isEmpty()) {
            // 未收录的冷门平台交回 pty4j 自身的 ExtractedNative 处理。
            initialized.set(true);
            return;
        }

        Path versionRoot = nativeRoot.resolve(NATIVE_BUNDLE_VERSION);
        Path targetDir = versionRoot.resolve(subPath);
        Files.createDirectories(targetDir);

        ClassLoader loader = Pty4jNativeBootstrap.class.getClassLoader();
        for (String fileName : files) {
            Path destination = targetDir.resolve(fileName);
            if (Files.isRegularFile(destination)) {
                continue;
            }
            String resourcePath = RESOURCE_PREFIX + subPath + "/" + fileName;
            try (InputStream in = loader.getResourceAsStream(resourcePath)) {
                if (in == null) {
                    throw new IOException("缺少 pty4j 原生资源: " + resourcePath);
                }
                Path tempFile = targetDir.resolve(fileName + ".tmp-" + ProcessHandle.current().pid());
                Files.copy(in, tempFile, StandardCopyOption.REPLACE_EXISTING);
                markExecutableIfNeeded(tempFile, fileName);
                moveAtomically(tempFile, destination);
            }
        }

        System.setProperty(PtyUtil.PREFERRED_NATIVE_FOLDER_KEY, versionRoot.toString());
        initialized.set(true);
        log.info("已就绪 pty4j 原生库目录: {}", targetDir);
    }

    /** 与 {@code PtyUtil#getNativeLibraryOsArchSubPath()} 保持同一口径。 */
    static String resolveOsArchSubPath() {
        if (Platform.isWindows()) {
            return "win/" + Platform.ARCH;
        }
        if (Platform.isMac()) {
            return "darwin";
        }
        if (Platform.isLinux()) {
            return "linux/" + Platform.ARCH;
        }
        if (Platform.isFreeBSD()) {
            return "freebsd/" + Platform.ARCH;
        }
        return Platform.RESOURCE_PREFIX;
    }

    private static void markExecutableIfNeeded(Path file, String fileName) {
        if (Platform.isWindows() || !EXECUTABLE_FILES.contains(fileName)) {
            return;
        }
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE,
                    PosixFilePermission.OWNER_EXECUTE,
                    PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_EXECUTE,
                    PosixFilePermission.OTHERS_READ,
                    PosixFilePermission.OTHERS_EXECUTE
            );
            Files.setPosixFilePermissions(file, perms);
        } catch (IOException | UnsupportedOperationException ignored) {
            file.toFile().setExecutable(true, false);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
