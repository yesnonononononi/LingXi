package com.summit.dp.profile.infrastructure.crypto;

import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 配置包加解密：口令正确可还原，口令错误与非配置包都必须明确失败。 */
class ProfileCipherTest {

    private static final String PASSWORD = "lingxi-profile";

    private final ProfileCipher cipher = new ProfileCipher();

    @Test
    void encryptThenDecryptRestoresPayload() {
        byte[] payload = "{\"models\":[]}".getBytes(StandardCharsets.UTF_8);
        byte[] archive = cipher.encrypt(payload, PASSWORD);

        assertFalse(java.util.Arrays.equals(payload, archive), "密文不得包含明文");
        assertArrayEquals(payload, cipher.decrypt(archive, PASSWORD));
    }

    @Test
    void wrongPasswordFails() {
        byte[] archive = cipher.encrypt("payload".getBytes(StandardCharsets.UTF_8), PASSWORD);

        ClientException error = assertThrows(ClientException.class, () -> cipher.decrypt(archive, "wrong-password"));
        assertTrue(error.getMessage().contains("口令"), "错口令要指向口令，而不是笼统失败");
    }

    @Test
    void nonPackageFileIsRejected() {
        byte[] notAPackage = "not-a-lingxi-package".getBytes(StandardCharsets.UTF_8);

        ClientException error = assertThrows(ClientException.class, () -> cipher.decrypt(notAPackage, PASSWORD));
        assertTrue(error.getMessage().contains("配置包"));
    }
}
