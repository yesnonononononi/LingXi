package com.summit.lx.shared.build;

/**
 * 构建期元数据：应用版本与接入协议版本。
 *
 * <p>版本来自 jar 清单的 {@code Implementation-Version}（构建脚本把 frontend/package.json 的版本号
 * 传进 Maven 写在那里），所以随包桌面包与上传到远端主机的同一个 jar 报出来的版本天然一致；
 * 源码直跑（IDE / {@code mvn spring-boot:run}）时清单里没有这一项，回落 {@code dev}。</p>
 */
public final class AppBuildInfo {

    /**
     * 接入层协议版本：握手签名原文或身份字段语义发生不兼容变更时才递增。
     * 客户端据此判断远端兼容性，不因界面补丁版本变化而拒绝远端。
     */
    public static final int PROTOCOL_VERSION = 1;

    private static final String VERSION = resolveVersion();

    private AppBuildInfo() {
    }

    /** 应用版本号；开发态为 {@code dev}。 */
    public static String version() {
        return VERSION;
    }

    private static String resolveVersion() {
        String version = AppBuildInfo.class.getPackage().getImplementationVersion();
        return version == null || version.isBlank() ? "dev" : version;
    }
}
