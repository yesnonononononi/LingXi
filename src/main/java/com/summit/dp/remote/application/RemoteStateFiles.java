package com.summit.dp.remote.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * 接入层状态文件的唯一写入方式。
 *
 * <p>状态目录里放的是签署私钥、实例标识与一次性接入码，两条性质必须由落盘方式保证：</p>
 *
 * <ul>
 *   <li><b>只有属主可读</b>：Linux/macOS 默认 umask 是 022，直接写出来就是 0644，
 *       同机任何用户都能拿到 RSA 签署私钥，进而伪造任意已登记设备的 token。
 *       权限必须在文件最终名字上生效，不能「先写内容再 chmod」—— 那个窗口里文件是全局可读的。</li>
 *   <li><b>要么是旧内容，要么是新内容</b>：直接覆盖写，写到一半掉电就是半截 JSON，
 *       下次启动按「密钥损坏」重建，全部客户端指纹失配。临时文件 + 原子替换把这条挡住。</li>
 * </ul>
 *
 * <p>Windows 没有 POSIX 权限位（{@code setPosixFilePermissions} 抛
 * {@link UnsupportedOperationException}）：状态目录位于用户 profile 下，继承的 ACL 已排除其他用户。</p>
 */
final class RemoteStateFiles {

    private static final String OWNER_ONLY_FILE = "rw-------";
    private static final String OWNER_ONLY_DIRECTORY = "rwx------";
    private static final String TEMP_SUFFIX = ".tmp";

    private RemoteStateFiles() {
    }

    /**
     * 原子写入一个状态文件：先以仅属主权限创建同目录临时文件并写入，再替换目标文件。
     *
     * @param file    目标文件
     * @param content 完整内容（UTF-8）
     * @throws IOException 目录不可建、写不进或替换失败
     */
    static void write(Path file, String content) throws IOException {
        Path directory = file.getParent();
        prepareDirectory(directory);
        Path temp = createOwnerOnlyTempFile(directory, file.getFileName().toString());
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // 文件系统不支持原子替换（跨设备目录、部分网络盘）：退化为普通替换，
                // 仍然保留了「临时文件已写完」这一半收益。
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    /**
     * 创建状态目录并收紧到属主可读写执行。
     *
     * @param directory 状态目录
     * @throws IOException 目录不可建
     */
    static void prepareDirectory(Path directory) throws IOException {
        Files.createDirectories(directory);
        restrictToOwner(directory, OWNER_ONLY_DIRECTORY);
    }

    private static Path createOwnerOnlyTempFile(Path directory, String prefix) throws IOException {
        try {
            return Files.createTempFile(directory, prefix + ".", TEMP_SUFFIX,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(OWNER_ONLY_FILE)));
        } catch (UnsupportedOperationException e) {
            // Windows 无 POSIX 权限位，见类注释。
            return Files.createTempFile(directory, prefix + ".", TEMP_SUFFIX);
        }
    }

    private static void restrictToOwner(Path path, String permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        } catch (UnsupportedOperationException e) {
            // Windows 无 POSIX 权限位，见类注释。
        }
    }
}
