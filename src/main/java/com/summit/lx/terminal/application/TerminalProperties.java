package com.summit.lx.terminal.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

/**
 * 交互式终端运行配置。
 *
 * @param maxSessions            全局允许同时活跃的终端会话上限
 * @param maxSessionsPerDevice   单设备允许同时活跃的终端会话上限
 * @param openHandshakeTimeout   建连后等待客户端发送 {@code open} 首帧的超时时间
 * @param flowControlWindowBytes 单会话服务端信用流控窗口字节数
 * @param heartbeatInterval      应用层心跳间隔
 * @param nativeDirectory        Fat JAR 环境下 {@code pty4j} 原生库解包目录
 */
@ConfigurationProperties("lingxi.terminal")
public record TerminalProperties(
        Integer maxSessions,
        Integer maxSessionsPerDevice,
        Duration openHandshakeTimeout,
        Integer flowControlWindowBytes,
        Duration heartbeatInterval,
        Path nativeDirectory
) {
    public TerminalProperties {
        maxSessions = maxSessions == null || maxSessions <= 0 ? 16 : maxSessions;
        maxSessionsPerDevice = maxSessionsPerDevice == null || maxSessionsPerDevice <= 0 ? 8 : maxSessionsPerDevice;
        openHandshakeTimeout = openHandshakeTimeout == null || openHandshakeTimeout.isNegative()
                || openHandshakeTimeout.isZero() ? Duration.ofSeconds(10) : openHandshakeTimeout;
        flowControlWindowBytes = flowControlWindowBytes == null || flowControlWindowBytes <= 0
                ? 131_072 : flowControlWindowBytes;
        heartbeatInterval = heartbeatInterval == null || heartbeatInterval.isNegative()
                || heartbeatInterval.isZero() ? Duration.ofSeconds(20) : heartbeatInterval;
        nativeDirectory = (nativeDirectory == null
                ? Path.of(System.getProperty("user.home"), ".lingxi", "native", "pty4j")
                : nativeDirectory).toAbsolutePath().normalize();
    }
}
