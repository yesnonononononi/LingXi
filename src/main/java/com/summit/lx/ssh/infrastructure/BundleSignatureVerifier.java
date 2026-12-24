package com.summit.lx.ssh.infrastructure;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Release 后端分发包的 Ed25519 验签与 SHA-256 校验器。
 *
 * <p>公钥与桌面宿主 {@code frontend/src-tauri/src/updater.rs} 中的 {@code UPDATE_PUBLIC_KEY_PEM}
 * 同源，由 {@code updateSignatureContract.test.cjs} 守卫防止双端漂移。</p>
 */
@Component
public class BundleSignatureVerifier {

    static final String BUNDLE_PUBLIC_KEY_PEM =
            "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEAS6AFXz8kD4DCOy4IrSSkpF9X/hqkAwtuei+DwLaNrGg=\n-----END PUBLIC KEY-----";

    private static final int BUFFER_SIZE = 64 * 1024;
    private final PublicKey publicKey;

    @Autowired
    public BundleSignatureVerifier() {
        this(parseEd25519PublicKey(BUNDLE_PUBLIC_KEY_PEM));
    }

    BundleSignatureVerifier(PublicKey publicKey) {
        this.publicKey = publicKey;
    }

    /** 校验 {@code bundles-manifest.json} 原字节与其 Base64 Ed25519 签名。 */
    public boolean verifySignature(byte[] payload, String signatureBase64) {
        if (payload == null || signatureBase64 == null || signatureBase64.isBlank()) {
            return false;
        }
        try {
            byte[] signatureBytes = Base64.getDecoder().decode(signatureBase64.trim());
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(payload);
            return verifier.verify(signatureBytes);
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            return false;
        }
    }

    /** 流式计算文件 SHA-256 并以常量时间比对期望十六进制摘要。 */
    public boolean verifySha256(Path file, String expectedHex) throws IOException {
        if (file == null || !Files.isRegularFile(file) || expectedHex == null || expectedHex.isBlank()) {
            return false;
        }
        byte[] expected;
        try {
            expected = HexFormat.of().parseHex(expectedHex.trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM 缺少 SHA-256 摘要算法", impossible);
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream input = new DigestInputStream(Files.newInputStream(file), digest)) {
            while (input.read(buffer) != -1) {
                // 只消费字节更新摘要
            }
        }
        return MessageDigest.isEqual(digest.digest(), expected);
    }

    private static PublicKey parseEd25519PublicKey(String pem) {
        String body = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(body);
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("内置 Ed25519 发布公钥无法解析", e);
        }
    }
}
