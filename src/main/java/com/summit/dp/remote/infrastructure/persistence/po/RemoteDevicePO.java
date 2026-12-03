package com.summit.dp.remote.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 远程接入设备行：token 有效性判据的落点。
 *
 * <p>鉴权链路只做一件事：token 里的 {@code device_id} 在 {@code remote_device} 里存在即放行。
 * 撤销设备 = 删这一行，已发出去的 token 立刻失效。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("remote_device")
public class RemoteDevicePO {

    /** 设备标识，也是 JWT 的 subject；本机桌面端固定为 {@code local-desktop}。 */
    @TableId(type = IdType.INPUT)
    private String deviceId;

    /** 展示名：手机端配对时由用户填写，桌面端固定为「本机桌面端」。 */
    private String name;

    /** 设备类型：{@code DESKTOP} / {@code MOBILE}。 */
    private String kind;

    private Instant createdAt;
}
