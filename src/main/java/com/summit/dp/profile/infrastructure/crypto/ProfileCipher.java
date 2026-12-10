package com.summit.dp.profile.infrastructure.crypto;

import com.summit.dp.shared.exception.ClientException;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * 配置包的口令加解密：PBKDF2WithHmacSHA256 派生密钥 + AES-256-GCM。
 *
 * <p><b>为什么是口令而不是设备密钥</b>：配置包的目的就是换一台机器解开。设备绑定型密钥
 * （DPAPI 之类）在另一台机器上必然失效，与功能目标直接冲突。无服务端就没有数据库可查口令、
 * 也没有恢复码可发，因此口令是唯一的门禁，忘记即永久不可解 —— 这是方案本身的代价。</p>
 *
 * <p><b>包格式</b>（唯一实现处，字段顺序即契约）：</p>
 * <pre>
 * magic       "LXPROFILE1"  (10B)
 * salt        16B 随机
 * iv          12B 随机
 * ciphertext  AES-256-GCM 密文 + 16B tag
 * </pre>
 *
 * <p>GCM 自带完整性校验，因此不额外写摘要：错口令与文件损坏都会在解密时表现为 tag 校验失败。</p>
 */
public class ProfileCipher {

    /** 包标识：先声明后加密，避免把无关文件的密文当成配置包解析。 */
    private static final byte[] MAGIC = "LXPROFILE1".getBytes(StandardCharsets.US_ASCII);

    private static final int SALT_LENGTH = 16;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int ITERATIONS = 210_000;
    private static final int KEY_BITS = 256;

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String KDF = "PBKDF2WithHmacSHA256";

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 加密配置包载荷。 */
    public byte[] encrypt(byte[] payload, String password) {
        byte[] salt = randomBytes(SALT_LENGTH);
        byte[] iv = randomBytes(IV_LENGTH);
        byte[] cipherText = crypt(Cipher.ENCRYPT_MODE, payload, password, salt, iv);
        return ByteBuffer.allocate(MAGIC.length + SALT_LENGTH + IV_LENGTH + cipherText.length)
                .put(MAGIC)
                .put(salt)
                .put(iv)
                .put(cipherText)
                .array();
    }

    /** 解密配置包载荷；口令不对或文件损坏时给出可执行的明确失败。 */
    public byte[] decrypt(byte[] archive, String password) {
        int headerLength = MAGIC.length + SALT_LENGTH + IV_LENGTH;
        if (archive == null || archive.length <= headerLength || !startsWithMagic(archive)) {
            throw new ClientException("这不是 LingXi 配置包，或文件已损坏");
        }
        ByteBuffer buffer = ByteBuffer.wrap(archive);
        buffer.position(MAGIC.length);
        byte[] salt = new byte[SALT_LENGTH];
        byte[] iv = new byte[IV_LENGTH];
        buffer.get(salt);
        buffer.get(iv);
        byte[] cipherText = new byte[buffer.remaining()];
        buffer.get(cipherText);
        return crypt(Cipher.DECRYPT_MODE, cipherText, password, salt, iv);
    }

    private byte[] crypt(int mode, byte[] input, String password, byte[] salt, byte[] iv) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(mode, deriveKey(password, salt), new GCMParameterSpec(TAG_BITS, iv));
            return cipher.doFinal(input);
        } catch (AEADBadTagException e) {
            throw new ClientException("口令不对，或配置包已损坏", e);
        } catch (GeneralSecurityException e) {
            throw new ClientException("配置包加解密失败", e);
        }
    }

    private SecretKeySpec deriveKey(String password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS);
        try {
            byte[] key = SecretKeyFactory.getInstance(KDF).generateSecret(spec).getEncoded();
            return new SecretKeySpec(key, "AES");
        } finally {
            spec.clearPassword();
        }
    }

    private boolean startsWithMagic(byte[] archive) {
        return Arrays.equals(archive, 0, MAGIC.length, MAGIC, 0, MAGIC.length);
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
