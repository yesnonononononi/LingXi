package com.summit.dp.remote.domain.model;

/**
 * 远程接入设备类型。
 *
 * <p>只区分「本机桌面端」与「手机等外部设备」：前者是客户端自己的身份，不允许撤销；
 * 后者是用户配对进来的，随时可踢。类型不参与鉴权判定（鉴权只认 device_id 是否在台账里），
 * 仅用于界面分类与撤销保护。</p>
 */
public enum RemoteDeviceKind {
    /** 本机桌面客户端，由启动期 ensure，不可撤销。 */
    DESKTOP,
    /** 通过配对码接入的外部设备（手机 / 平板）。 */
    MOBILE
}
