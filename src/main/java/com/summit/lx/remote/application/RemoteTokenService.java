package com.summit.lx.remote.application;

import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Date;

/**
 * 访问令牌的签发与解析。
 *
 * <p>签名通过只说明「这串 token 是我这台后端签的」，说明不了「这个设备还有权访问」——
 * 后者的唯一判据是台账里还存在对应的 device_id，由鉴权过滤器负责回查。
 * 两层分开的好处是撤销设备不需要换密钥，也不必维护黑名单。</p>
 *
 * <p><b>为什么带 {@code iss}</b>：同一台客户端会连多个后端，令牌必须能自证来源。
 * 验签用的公钥本来就各不相同，但显式校验 issuer 让「拿 A 的令牌打 B」在解析阶段就被拒绝，
 * 而不是依赖「顺手也没验过」。</p>
 *
 * <p><b>有效期取短</b>：客户端持有设备私钥，随时可以重新握手换新令牌，
 * 所以长有效期没有收益，只有泄露窗口。</p>
 */
@Service
public class RemoteTokenService {

    private static final String CLAIM_NAME = "name";
    private static final String CLAIM_KIND = "kind";

    private final RemoteSigningKeyStore signingKeys;
    private final RemoteInstance instance;
    private final RemoteAccessProperties properties;

    public RemoteTokenService(RemoteSigningKeyStore signingKeys, RemoteInstance instance,
                              RemoteAccessProperties properties) {
        this.signingKeys = signingKeys;
        this.instance = instance;
        this.properties = properties;
    }

    /** 为已登记设备签发 token。 */
    public String issue(RemoteDevice device) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(device.deviceId())
                .issuer(instance.id())
                .claim(CLAIM_NAME, device.name())
                .claim(CLAIM_KIND, device.kind().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(properties.tokenTtl())))
                .signWith(signingKeys.keyPair().getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    /** 令牌有效期剩余多少秒；客户端据此决定何时重新握手。 */
    public long ttlSeconds() {
        return properties.tokenTtl().toSeconds();
    }

    /**
     * 解析并校验 token：签名、有效期、签发者三者都必须成立。
     *
     * @throws io.jsonwebtoken.JwtException 签名不符、已过期、签发者不符或结构非法
     */
    public RemoteToken resolve(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(signingKeys.keyPair().getPublic())
                .requireIssuer(instance.id())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return new RemoteToken(claims.getSubject(),
                claims.get(CLAIM_NAME, String.class),
                RemoteDeviceKind.valueOf(claims.get(CLAIM_KIND, String.class)));
    }
}
