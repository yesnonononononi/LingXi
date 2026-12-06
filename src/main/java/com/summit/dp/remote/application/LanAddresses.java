package com.summit.dp.remote.application;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * 本机对手机「真的能连上」的地址判据与枚举。
 *
 * <p><b>为什么不能只排除回环</b>：本机往往同时挂着代理 TUN、WSL、VMware 等多张虚拟网卡，
 * 它们都有正常的 IPv4 地址，但手机根本路由不到 —— 把 6 个地址全列给用户，等于让他逐个试错。
 * 这里用地址判据（而不是网卡名）兜住：网卡名随工具和语言变化，地址段是协议事实。</p>
 *
 * <p><b>判据只有一份</b>：{@link #useableHost(InetAddress)} 是唯一入口，枚举与任何未来的调用点
 * 都必须走它，避免出现「这里过滤了、那里没过滤」的两套口径。</p>
 *
 * <p><b>输出形态即 URL 形态</b>：IPv6 必须带方括号（{@code [2408:...]}），前端只负责在后面接
 * {@code :port}。返回裸地址会让前端拼出非法 URL —— 那是唯一一处需要知道方括号的地方，
 * 就应该放在这里，而不是散到每个调用方。</p>
 */
public final class LanAddresses {

    /**
     * 不可用网段：{@code 198.18.0.0/15} 是 RFC 2544 的基准测试段，
     * 被代理工具（如 Mihomo TUN）当作 fake-ip 池使用，地址看起来正常但不可路由。
     *
     * <p>其余判定（回环、链路本地、未指定、组播）用 JDK 现成的语义方法表达，
     * 不再为每个网段加分支。</p>
     */
    private static final List<Range> UNUSEABLE_RANGES = List.of(
            Range.of(198, 18, 0, 0, 15));

    private LanAddresses() {
    }

    /**
     * 枚举本机所有可用地址，按网卡自然顺序返回，元素可直接拼 {@code :port} 成 URL。
     *
     * @return 可用地址的 host 形态；一张可用网卡都没有时为空列表
     * @throws SocketException 网卡枚举本身失败，由调用方转成提示文案
     */
    public static List<String> collect() throws SocketException {
        List<String> hosts = new ArrayList<>();
        for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                continue;
            }
            for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                useableHost(address).ifPresent(hosts::add);
            }
        }
        return hosts;
    }

    /**
     * 判断单个地址手机能否连上，并给出可直接拼 URL 的 host 形态。
     *
     * @param address 待判定地址，{@code null} 视为不可用
     * @return 可用时返回 host（IPv6 带方括号），不可用时为空
     */
    public static Optional<String> useableHost(InetAddress address) {
        if (!useable(address)) {
            return Optional.empty();
        }
        String host = address.getHostAddress();
        return address instanceof Inet6Address ? Optional.of("[" + host + "]") : Optional.of(host);
    }

    /**
     * 唯一的「手机能不能连」判据。
     *
     * @param address 待判定地址，{@code null} 视为不可用
     * @return 可用返回 {@code true}
     */
    static boolean useable(InetAddress address) {
        if (address == null) {
            return false;
        }
        // 回环、链路本地（IPv4 169.254/16 与 IPv6 fe80::/10）、未指定、组播：都不可达。
        if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        return !fallsIntoUnuseableRange(address);
    }

    /** 逐个比对不可用网段；段表只有一条，新增网段时改常量即可。 */
    private static boolean fallsIntoUnuseableRange(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] bytes = address.getAddress();
        for (Range range : UNUSEABLE_RANGES) {
            if (range.contains(bytes)) {
                return true;
            }
        }
        return false;
    }

    /** IPv4 网段：{@code network} 按 {@code prefixBits} 前缀比对。 */
    private record Range(byte[] network, int prefixBits) {

        static Range of(int first, int second, int third, int fourth, int prefixBits) {
            return new Range(new byte[] {(byte) first, (byte) second, (byte) third, (byte) fourth}, prefixBits);
        }

        boolean contains(byte[] address) {
            int fullBytes = prefixBits / 8;
            for (int index = 0; index < fullBytes; index++) {
                if (address[index] != network[index]) {
                    return false;
                }
            }
            int remainingBits = prefixBits % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xFF << (8 - remainingBits) & 0xFF;
            return (address[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
