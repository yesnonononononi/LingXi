package com.summit.dp.remote.application;

import com.summit.dp.remote.domain.model.RemoteDevice;
import com.summit.dp.remote.domain.model.RemoteDeviceKind;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import javax.crypto.SecretKey;

/**
 * token 的签发与解析。
 *
 * <p>签名通过只说明「这串 token 是我签的」，说明不了「这个设备还有权访问」——
 * 后者的唯一判据是台账里还存在对应的 device_id，由鉴权过滤器负责回查。
 * 两层分开的好处是撤销设备不需要换密钥，也不必维护黑名单。</p>
 */
@Service
public class RemoteTokenService {

    private static final String CLAIM_NAME = "name";
    private static final String CLAIM_KIND = "kind";

    private final RemoteSecretStore secretStore;
    private final RemoteAccessProperties properties;

    public RemoteTokenService(RemoteSecretStore secretStore, RemoteAccessProperties properties) {
        this.secretStore = secretStore;
        this.properties = properties;
    }

    /** 为已登记设备签发 token。 */
    public String issue(RemoteDevice device) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(device.deviceId())
                .claim(CLAIM_NAME, device.name())
                .claim(CLAIM_KIND, device.kind().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(properties.tokenTtlDays(), ChronoUnit.DAYS)))
                .signWith(key())
                .compact();
    }

    /**
     * 解析并校验 token。
     *
     * @throws io.jsonwebtoken.JwtException 签名不符、已过期或结构非法
     */
    public RemoteToken resolve(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        return new RemoteToken(claims.getSubject(),
                claims.get(CLAIM_NAME, String.class),
                RemoteDeviceKind.valueOf(claims.get(CLAIM_KIND, String.class)));
    }

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secretStore.secret().getBytes(StandardCharsets.UTF_8));
    }
}
