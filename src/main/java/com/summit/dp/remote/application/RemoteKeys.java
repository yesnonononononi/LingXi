package com.summit.dp.remote.application;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 设备公钥的解析、指纹计算与签名校验。
 *
 * <p><b>设备密钥固定为 Ed25519</b>：客户端只需生成一对密钥、对一段随机文本签名，
 * 没有任何参数协商与填充策略，客户端实现（Node {@code crypto}、WebCrypto、Android Keystore）
 * 都不需要额外依赖。服务端用 JDK 21 自带的 {@code Ed25519} 实现验签。</p>
 *
 * <p>公钥在线路上用 X.509 SubjectPublicKeyInfo 的 DER 再做 Base64，与 JWK/OpenSSH 之外的
 * 通用形态一致，避免自定义编码。</p>
 */
final class RemoteKeys {

    /** 指纹前缀沿用 OpenSSH 观感；后面是公钥 DER 的 SHA-256，Base64URL 无填充。 */
    private static final String FINGERPRINT_PREFIX = "SHA256:";

    /** 握手签名原文的域前缀：把握手签名与「对任意文本签名」分开。 */
    private static final String HANDSHAKE_DOMAIN = "lingxi-auth-v1";

    private RemoteKeys() {
    }

    /**
     * 握手签名的原文：域前缀 + 后端身份 + 设备标识 + 挑战串，逐段换行分隔。
     *
     * <p><b>为什么不能只签裸挑战串</b>：客户端用同一把私钥连多台后端。只签服务端下发的随机串时，
     * 一台恶意后端可以把诚实后端 A 的挑战串转给客户端签，再把签名中继回 A 换 A 的令牌；
     * 而且它能把客户端当成「对任意文本签名」的预言机。把后端身份（实例标识 + 签署密钥指纹）
     * 与设备标识一同纳入原文后，签名只对「这台后端上的这个设备」成立：
     * 客户端按自己当前连接的那台后端组装原文，服务端按自己的身份组装，中继与任意文本签名都不成立。</p>
     *
     * @param instanceId  后端实例标识
     * @param fingerprint 后端签署密钥指纹
     * @param deviceId    设备标识
     * @param challenge   挑战串原文
     * @return 待签名的 UTF-8 字节
     */
    static byte[] handshakePayload(String instanceId, String fingerprint, String deviceId, String challenge) {
        return (HANDSHAKE_DOMAIN + "\n" + instanceId + "\n" + fingerprint + "\n" + deviceId + "\n" + challenge)
                .getBytes(StandardCharsets.UTF_8);
    }

    /** 公钥指纹：同一把密钥在任何机器上算出的值都相同，客户端据此识别后端身份。 */
    static String fingerprint(PublicKey key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return FINGERPRINT_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /**
     * 解析客户端上报的 Ed25519 公钥。
     *
     * @param base64Der X.509 DER 的 Base64 文本
     * @throws IllegalArgumentException 文本不是合法的 Ed25519 公钥
     */
    static PublicKey parseEd25519(String base64Der) {
        try {
            byte[] der = Base64.getDecoder().decode(base64Der.trim());
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalArgumentException("设备公钥无法解析", e);
        }
    }

    /**
     * 校验设备对挑战串的签名。
     *
     * @param key       设备公钥
     * @param payload   挑战串的 UTF-8 字节
     * @param signature Base64 的签名原文
     * @return 签名与公钥、内容三者一致时为 true；结构非法一律按校验失败处理
     */
    static boolean verifyEd25519(PublicKey key, byte[] payload, String signature) {
        try {
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(payload);
            return verifier.verify(Base64.getDecoder().decode(signature.trim()));
        } catch (Exception e) {
            return false;
        }
    }
}
