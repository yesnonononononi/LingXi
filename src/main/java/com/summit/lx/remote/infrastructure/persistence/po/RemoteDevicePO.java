package com.summit.lx.remote.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 远程接入设备行：访问资格的唯一判据面。
 *
 * <p>鉴权链路只做一件事：token 里的 {@code device_id} 在 {@code remote_device} 里存在即放行。
 * 撤销设备 = 删这一行，已发出去的 token 立刻失效。</p>
 *
 * <p>{@code public_key} 与 {@code fingerprint} 是设备身份，只用于握手换 token；
 * 校验 token 本身用的是后端自己的签署密钥，两者不要混淆。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("remote_device")
public class RemoteDevicePO {

    /** 设备标识，也是 JWT 的 subject；由后端生成。 */
    @TableId(type = IdType.INPUT)
    private String deviceId;

    /** 展示名：接入时由客户端填写。 */
    private String name;

    /** 设备类型：{@code DESKTOP} / {@code MOBILE}。 */
    private String kind;

    /** Ed25519 公钥（X.509 DER 的 Base64）；旧台账行为 null。 */
    private String publicKey;

    /** 公钥指纹，库内唯一。 */
    private String fingerprint;

    private Instant createdAt;
}
