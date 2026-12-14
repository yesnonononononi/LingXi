package com.summit.dp.remote.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 后端自身的签署密钥（相当于 SSH 的 host key）。
 *
 * <p><b>为什么必须每台后端独立且跨重启稳定</b>：客户端首次连接时记下这把密钥的指纹，
 * 今后每次连接都核对 —— 指纹变了就说明连到的不再是当初那台后端。密钥每次启动随机生成
 * 会让核对永远失败；用同一把全网常量则任何人都能冒充任何后端。</p>
 *
 * <p><b>文件损坏时的出口只有重建</b>：重建意味着指纹改变，所有客户端都会拒绝连接，
 * 必须走「删除旧记录并重新接入」。这是刻意的：客户端无法区分「我重建了」和「有人在链路上
 * 冒充」，放宽这一条等于让冒充变得可行。</p>
 *
 * <p>算法取 RSA-2048 + RS256：JDK 自带，jjwt 原生支持，不引入额外密码学依赖。
 * 它只用于签发给客户端的访问令牌，不参与设备身份 —— 设备身份是客户端自持的 Ed25519 密钥。</p>
 */
@Slf4j
@Component
public class RemoteSigningKeyStore {

    private static final String FILE_NAME = "signing-key.json";
    private static final int RSA_BITS = 2048;

    private final Path file;
    private final ObjectMapper objectMapper;

    private volatile KeyPair cached;

    public RemoteSigningKeyStore(RemoteAccessProperties properties, ObjectMapper objectMapper) {
        this.file = properties.stateDirectory().resolve(FILE_NAME);
        this.objectMapper = objectMapper;
    }

    public KeyPair keyPair() {
        KeyPair current = cached;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (cached == null) {
                cached = loadOrCreate();
            }
            return cached;
        }
    }

    /** 后端身份指纹；客户端记的就是这个值。 */
    public String fingerprint() {
        return RemoteKeys.fingerprint(keyPair().getPublic());
    }

    private KeyPair loadOrCreate() {
        if (!Files.isRegularFile(file)) {
            KeyPair created = generate();
            write(created);
            log.info("远程接入：已生成后端签署密钥 path={}", file);
            return created;
        }
        try {
            KeyFile loaded = objectMapper.readValue(Files.readString(file, StandardCharsets.UTF_8), KeyFile.class);
            return new KeyPair(parsePublic(loaded.publicKey()), parsePrivate(loaded.privateKey()));
        } catch (Exception e) {
            log.warn("签署密钥文件不可用，将重新生成: {} ({})", file, e.toString());
        }
        KeyPair rebuilt = generate();
        write(rebuilt);
        /*
         * 重建密钥会改变后端指纹：已签发的 token 全部失效，且所有客户端都会因指纹不符拒绝连接，
         * 需要逐个「删除旧记录并重新接入」。这条日志是排查「客户端突然连不上」的唯一线索，
         * 因此固定 WARN 并写明影响；首次安装生成密钥不会走到这里。
         */
        log.warn("远程接入签署密钥已重新生成，后端指纹随之变化：已签发 token 全部失效，"
                + "各客户端需删除旧记录后重新接入 path={}", file);
        return rebuilt;
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(RSA_BITS);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException("RSA 密钥对生成失败", e);
        }
    }

    private static PublicKey parsePublic(String base64Der) throws Exception {
        return KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64Der)));
    }

    private static PrivateKey parsePrivate(String base64Der) throws Exception {
        return KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64Der)));
    }

    private void write(KeyPair pair) {
        KeyFile content = new KeyFile(
                Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
        try {
            RemoteStateFiles.write(file, objectMapper.writeValueAsString(content));
        } catch (IOException e) {
            throw new UncheckedIOException("远程接入签署密钥落盘失败: " + file, e);
        }
    }

    private record KeyFile(String publicKey, String privateKey) {
    }
}
