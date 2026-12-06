package com.summit.dp.remote.application;

import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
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
 * 它们都有正常的 IPv4 地址（实测 {@code 172.21.80.1}、{@code 192.168.214.1}、{@code 192.168.100.1}），
 * 但手机根本路由不到 —— 全列给用户等于让他逐个试错。</p>
 *
 * <p><b>判据取「操作系统出网用的那张网卡」</b>：虚拟网卡的地址段与真实局域网是重叠的
 * （实测 VMware 占 {@code 192.168.100.1/24}，WLAN 是 {@code 192.168.5.191/24}，同属
 * {@code 192.168/16}），按网段排除必然连真机地址一起误杀；网卡名随系统语言变化，实测
 * Windows 上虚拟网卡的 {@code isVirtual()} 也全为 {@code false}，都不具区分度。让操作系统
 * 自己指出出网走哪张网卡，是对「手机能不能连」最贴近事实的回答，且不依赖任何网段表。</p>
 *
 * <p><b>判据只有一份</b>：{@link #select} 是唯一的筛选入口，枚举与任何未来的调用点
 * 都必须走它，避免出现「这里过滤了、那里没过滤」的两套口径。</p>
 *
 * <p><b>输出形态即 URL 形态</b>：IPv6 必须带方括号（{@code [2408:...]}），前端只负责在后面接
 * {@code :port}。返回裸地址会让前端拼出非法 URL —— 那是唯一一处需要知道方括号的地方，
 * 就应该放在这里，而不是散到每个调用方。</p>
 */
public final class LanAddresses {

    /** 用来问操作系统「出网走哪张网卡」的地址；UDP connect 不发包，只触发一次路由选择。 */
    private static final String ROUTE_PROBE = "8.8.8.8";

    /** 代理工具当作 fake-ip 池使用的网段：{@code 198.18.0.0/15} 是 RFC 2544 基准测试段。 */
    private static final int FAKE_IP_FIRST = 0xC6120000;

    private static final int FAKE_IP_MASK = 0xFFFE0000;

    private LanAddresses() {
    }

    /**
     * 枚举手机可能连上的地址：出网网卡上的地址在前，出网源地址排第一。
     *
     * <p>断网或只有虚拟网卡时没有出网网卡，此时退化为「所有语义上可用的地址」，
     * 免得界面在离线场景下一个候选都不给。</p>
     *
     * @return 可用地址的 host 形态，元素可直接拼 {@code :port} 成 URL
     * @throws SocketException 网卡枚举本身失败，由调用方转成提示文案
     */
    public static List<String> collect() throws SocketException {
        List<Nic> nics = enumerate();
        Optional<InetAddress> routed = routedAddress();
        String routedNic = routed.map(address -> nicOf(nics, address)).orElse(null);
        return select(nics, routedNic, routed.orElse(null));
    }

    /**
     * 唯一的筛选入口：出网网卡上的地址，出网源地址排第一。
     *
     * @param nics          本机已启用的非回环网卡及其地址
     * @param routedNic     操作系统出网所用网卡的名字；为空表示没有默认路由
     * @param routedAddress 出网源地址，排在结果首位；为空时按网卡顺序排列
     * @return 可直接拼 {@code :port} 的 host 列表
     */
    static List<String> select(List<Nic> nics, String routedNic, InetAddress routedAddress) {
        List<String> hosts = new ArrayList<>();
        for (Nic nic : nics) {
            if (routedNic != null && !routedNic.equals(nic.name())) {
                continue;
            }
            for (InetAddress address : nic.addresses()) {
                useableHost(address).ifPresent(hosts::add);
            }
        }
        if (routedAddress != null) {
            useableHost(routedAddress).ifPresent(host -> {
                hosts.remove(host);
                hosts.add(0, host);
            });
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
        if (!reachable(address)) {
            return Optional.empty();
        }
        String host = address.getHostAddress();
        return address instanceof Inet6Address ? Optional.of("[" + host + "]") : Optional.of(host);
    }

    /**
     * 操作系统当前出网使用的源地址，也就是手机最可能连上的那一个。
     *
     * @return 出网源地址；没有默认路由时为空（离线，或只挂着虚拟网卡）
     */
    public static Optional<InetAddress> routedAddress() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(InetAddress.getByName(ROUTE_PROBE), 53);
            InetAddress source = socket.getLocalAddress();
            return reachable(source) ? Optional.of(source) : Optional.empty();
        } catch (Exception noRoute) {
            // 没有默认路由是正常状态（离线、只有虚拟网卡），不是需要报的错误。
            return Optional.empty();
        }
    }

    /**
     * 枚举本机已启用的非回环网卡。
     *
     * @return 网卡及其 IPv4/IPv6 地址
     * @throws SocketException 网卡枚举本身失败
     */
    private static List<Nic> enumerate() throws SocketException {
        List<Nic> nics = new ArrayList<>();
        for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                continue;
            }
            List<InetAddress> addresses = new ArrayList<>();
            for (InterfaceAddress entry : networkInterface.getInterfaceAddresses()) {
                addresses.add(entry.getAddress());
            }
            nics.add(new Nic(networkInterface.getName(), addresses));
        }
        return nics;
    }

    /** 持有该地址的网卡名，找不到时为空。 */
    private static String nicOf(List<Nic> nics, InetAddress address) {
        for (Nic nic : nics) {
            if (nic.addresses().contains(address)) {
                return nic.name();
            }
        }
        return null;
    }

    /**
     * 地址层的可达性判定。
     *
     * @param address 待判定地址，{@code null} 视为不可用
     * @return 可用返回 {@code true}
     */
    private static boolean reachable(InetAddress address) {
        if (address == null) {
            return false;
        }
        // 回环、链路本地（IPv4 169.254/16 与 IPv6 fe80::/10）、未指定、组播：都不可达。
        if (address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        return !isFakeIpPool(address);
    }

    /** 是否落在代理工具当 fake-ip 池用的那段地址里。 */
    private static boolean isFakeIpPool(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] bytes = address.getAddress();
        int value = ((bytes[0] & 0xFF) << 24) | ((bytes[1] & 0xFF) << 16)
                | ((bytes[2] & 0xFF) << 8) | (bytes[3] & 0xFF);
        return (value & FAKE_IP_MASK) == FAKE_IP_FIRST;
    }

    /** 一张已启用的网卡及其地址。 */
    record Nic(String name, List<InetAddress> addresses) {
    }
}
