package com.summit.dp.remote.domain.model;

import java.time.Instant;

/**
 * 远程接入设备。
 *
 * <p>设备身份由设备自己持有私钥，服务器这一行只存公钥与指纹：撤销设备就是删这一行，
 * 该设备此后既换不到新 token，已发出的 token 也因台账缺行而立刻失效。</p>
 *
 * @param deviceId    设备标识，由服务器生成，同时是 JWT 的 subject
 * @param name        展示名
 * @param kind        设备类型（仅展示用，不参与判定）
 * @param publicKey   Ed25519 公钥（X.509 DER 的 Base64）；旧台账行为 null，等于「未登记身份」
 * @param fingerprint 公钥指纹（{@code SHA256:...}），库内唯一
 * @param createdAt   登记时刻
 */
public record RemoteDevice(String deviceId, String name, RemoteDeviceKind kind,
                           String publicKey, String fingerprint, Instant createdAt) {

    /** 能否参与握手：没有公钥的行是旧凭证体系遗留，只能被撤销。 */
    public boolean hasIdentity() {
        return publicKey != null && !publicKey.isBlank();
    }
}
