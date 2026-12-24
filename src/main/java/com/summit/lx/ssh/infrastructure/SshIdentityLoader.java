package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.application.SshPaths;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.util.io.resource.PathResource;
import org.apache.sshd.common.util.security.SecurityUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;

/**
 * 私钥装载：探测与远端部署共用同一份「配置优先、常规私钥兜底」的口径。
 *
 * <p>带口令的私钥在无人值守场景（探测、自动部署）里无法解锁，如实记入 problems 而不是猜口令。</p>
 */
final class SshIdentityLoader {

    private static final List<String> DEFAULT_IDENTITY_NAMES =
            List.of("id_ed25519", "id_ecdsa", "id_rsa", "id_dsa");

    private SshIdentityLoader() {
    }

    /**
     * 配置指定了私钥就只试它；没指定才回退到 {@code ~/.ssh} 下的常规私钥名。
     */
    static List<Path> identityFiles(SshTarget target) {
        if (!target.identityFiles().isEmpty()) {
            return target.identityFiles().stream().map(SshPaths::expandHome).map(Path::of).toList();
        }
        Path sshDir = SshPaths.sshDirectory();
        return DEFAULT_IDENTITY_NAMES.stream()
                .map(sshDir::resolve)
                .filter(Files::isRegularFile)
                .toList();
    }

    /**
     * 把可用私钥装进会话。
     *
     * @return 成功装载的私钥数；为 0 时 {@code problems} 说明每一把为什么不可用
     */
    static int addIdentities(ClientSession session, SshTarget target, List<String> problems) {
        int loaded = 0;
        for (Path keyFile : identityFiles(target)) {
            if (!Files.isRegularFile(keyFile)) {
                problems.add("私钥文件不存在: " + keyFile);
                continue;
            }
            try (InputStream input = Files.newInputStream(keyFile)) {
                Iterable<KeyPair> pairs = SecurityUtils.loadKeyPairIdentities(
                        session, new PathResource(keyFile), input, FilePasswordProvider.EMPTY);
                if (pairs == null) {
                    problems.add("私钥格式无法解析: " + keyFile);
                    continue;
                }
                for (KeyPair pair : pairs) {
                    session.addPublicKeyIdentity(pair);
                    loaded++;
                }
            } catch (IOException | GeneralSecurityException e) {
                problems.add("私钥加载失败(" + keyFile + "): " + messageOf(e));
            }
        }
        return loaded;
    }

    private static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }
}
