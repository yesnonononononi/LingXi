package com.summit.dp.remote.application;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 设备接入码（相当于 SSH 里「把公钥装进 authorized_keys」的那一次带外动作）。
 *
 * <p><b>与旧配对码的区别</b>：旧码只能由已授权设备向 HTTP 端点申请，于是「第一台设备怎么进来的」
 * 无解，只能给回环地址开豁免。新码由后端启动时自己开一次口子，信任根落在文件系统权限上——
 * 读得到 {@code bootstrap-code} 的人才拿得到码，而同目录下的签署密钥本来就只有他读得到。</p>
 *
 * <p><b>为什么消费后要留标记</b>：不留标记的话每次重启都会重新下发一个接入码，
 * 等于常驻一个免凭证入口。标记存在期间不重开；确需重开时删掉标记文件再重启。</p>
 *
 * <p><b>为什么台账里没有桌面端时也重开</b>：设备被撤销或换了机器之后，客户端手里已无任何凭证，
 * 这是唯一能让它回来的路径。这个口子只在「一台设备都还没有」时打开，不是常驻状态。</p>
 */
@Slf4j
@Component
public class RemoteBootstrapCodes {

    /** 启动期接入码文件名；单次消费后删除。 */
    public static final String FILE_NAME = "bootstrap-code";
    /** 消费标记；存在即表示启动期接入码已经用过，不再自动下发。 */
    private static final String CONSUMED_MARKER = "bootstrap-consumed";

    private static final int CODE_BOUND = 1_000_000;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Issued> pending = new ConcurrentHashMap<>();
    private final Path directory;
    private final RemoteAccessProperties properties;

    public RemoteBootstrapCodes(RemoteAccessProperties properties) {
        this.directory = properties.stateDirectory();
        this.properties = properties;
    }

    /**
     * 启动期开一次接入窗口。
     *
     * @param desktopRegistered 台账里是否已有桌面端；没有时即使标记存在也重新下发
     */
    public synchronized void arm(boolean desktopRegistered) {
        Path file = codeFile();
        if (Files.isRegularFile(file)) {
            restore(file);
            return;
        }
        if (desktopRegistered && Files.exists(directory.resolve(CONSUMED_MARKER))) {
            return;
        }
        Issued code = generate(null, true);
        try {
            RemoteStateFiles.write(file, code.value());
        } catch (IOException e) {
            throw new IllegalStateException("设备接入码落盘失败: " + file, e);
        }
        log.info("远程接入：已下发设备接入码（一次性，用后即焚）path={}", file);
    }

    /**
     * 界面申请的一次性接入码：有效期内可用，与启动期接入码同一套消费逻辑。
     *
     * <p><b>以最新一个为准</b>：旧码在生成新码时一并作废。留着它们只是线性放大
     * 6 位数字的碰撞面，用户连点几下就等于把猜中概率乘上次数。</p>
     */
    public synchronized Issued issue() {
        pending.entrySet().removeIf(entry -> !entry.getValue().persistent());
        return generate(Instant.now().plusSeconds(properties.pairingCodeTtlSeconds()), false);
    }

    /**
     * 原子预占一个接入码：取出后即不可被其他并发请求使用，防止双花落库。
     *
     * <p>调用方在落库成功后必须调用 {@link #commit} 收尾，落库异常时调用 {@link #release} 归还。</p>
     *
     * @return 码存在且未过期时返回对应记录，否则返回 {@code null}
     */
    public synchronized Issued reserve(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        Issued removed = pending.remove(code.trim());
        if (removed == null) {
            return null;
        }
        if (removed.expiresAt() != null && removed.expiresAt().isBefore(Instant.now())) {
            return null;
        }
        return removed;
    }

    /**
     * 确认接入码已消费：若为启动期持久化码，删除磁盘文件并写入消费标记。
     *
     * @param reserved 由 {@link #reserve} 返回的接入码记录
     */
    public synchronized void commit(Issued reserved) {
        if (reserved != null && reserved.persistent()) {
            retire();
        }
    }

    /**
     * 登记失败时归还尚未过期的接入码，避免用户手里的入场券因库冲突被白白消耗。
     *
     * @param reserved 由 {@link #reserve} 返回的接入码记录
     */
    public synchronized void release(Issued reserved) {
        if (reserved == null) {
            return;
        }
        if (reserved.expiresAt() == null || !reserved.expiresAt().isBefore(Instant.now())) {
            pending.putIfAbsent(reserved.value(), reserved);
        }
    }

    /** 启动期接入码所在路径；不存在时返回仍然可写的目标路径，供日志提示。 */
    public Path codeFile() {
        return directory.resolve(FILE_NAME);
    }

    private void restore(Path file) {
        try {
            String value = Files.readString(file, StandardCharsets.UTF_8).trim();
            if (value.isEmpty()) {
                log.warn("接入码文件为空，本次不开放接入窗口 path={}", file);
                return;
            }
            pending.put(value, new Issued(value, null, true));
            log.info("远程接入：沿用上次未使用的设备接入码 path={}", file);
        } catch (IOException e) {
            // 读不出来就当作没有：此时不会开放接入窗口，重启或删文件后重试即可。
            log.warn("接入码文件读取失败，本次不开放接入窗口: {} ({})", file, e.getMessage());
        }
    }

    private void retire() {
        Path file = codeFile();
        try {
            Files.deleteIfExists(file);
            RemoteStateFiles.write(directory.resolve(CONSUMED_MARKER), Instant.now().toString());
        } catch (IOException e) {
            throw new IllegalStateException("接入码作废失败，删除 " + file + " 后重启即可重新下发", e);
        }
    }

    private Issued generate(Instant expiresAt, boolean persistent) {
        purgeExpired();
        while (true) {
            String value = String.format("%06d", random.nextInt(CODE_BOUND));
            Issued issued = new Issued(value, expiresAt, persistent);
            if (pending.putIfAbsent(value, issued) == null) {
                return issued;
            }
        }
    }

    private void purgeExpired() {
        Instant now = Instant.now();
        pending.entrySet().removeIf(entry -> {
            Instant expiresAt = entry.getValue().expiresAt();
            return expiresAt != null && expiresAt.isBefore(now);
        });
    }

    /**
     * 一个接入码。
     *
     * @param value      6 位数字
     * @param expiresAt  过期时刻；启动期接入码为 null，表示消费前一直有效
     * @param persistent 是否落在磁盘上；消费后需要一并删除文件并写标记
     */
    public record Issued(String value, Instant expiresAt, boolean persistent) {
    }
}
