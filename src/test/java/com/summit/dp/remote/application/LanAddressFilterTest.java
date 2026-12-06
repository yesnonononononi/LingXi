package com.summit.dp.remote.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「手机能不能连」的地址判据。
 *
 * <p>{@link LanAddresses#collect()} 的判据是「出网网卡上的地址」，而单地址层的
 * {@link LanAddresses#useableHost(InetAddress)} 只挡住语义上不可达的地址。两条线的区别正是不
 * 同虚拟网卡误报的关键：既有网卡的 {@code 192.168.100.1}（VMware）单看是合法地址，
 * 却只有出网网卡上的 {@code 192.168.5.191}（WLAN）该出现在配对码里。</p>
 */
class LanAddressFilterTest {

    private static InetAddress address(String literal) throws UnknownHostException {
        return InetAddress.getByName(literal);
    }

    @Test
    @DisplayName("LA-1 全局 IPv4 通过，且形态可直接拼 :port")
    void globalIpv4PassesInUrlReadyForm() throws UnknownHostException {
        Optional<String> host = LanAddresses.useableHost(address("192.168.5.191"));

        assertEquals(Optional.of("192.168.5.191"), host, "WLAN 地址是手机真正能连的那一个");
        assertTrue(LanAddresses.useableHost(address("100.118.113.23")).isPresent(),
                "Tailscale 的 CGNAT 地址同样是合法主机地址");
    }

    @Test
    @DisplayName("LA-2 代理 TUN 的 fake-ip 段被拒：198.18.0.0/15 是 RFC 2544 基准测试段")
    void proxyFakeIpRangeIsRejected() throws UnknownHostException {
        assertFalse(LanAddresses.useableHost(address("198.18.0.1")).isPresent(),
                "Mihomo TUN 的 fake-ip 地址永不可路由");
        assertFalse(LanAddresses.useableHost(address("198.19.255.254")).isPresent(),
                "/15 的另一半同样要拒");
        assertTrue(LanAddresses.useableHost(address("198.20.0.1")).isPresent(),
                "紧邻该段的公网地址不受影响，判据边界不能扩大");
    }

    @Test
    @DisplayName("LA-3 链路本地、回环、未指定、组播一律被拒")
    void unreachableAddressesAreRejected() throws UnknownHostException {
        assertFalse(LanAddresses.useableHost(address("169.254.10.20")).isPresent(), "IPv4 链路本地不可达");
        assertFalse(LanAddresses.useableHost(address("fe80::1")).isPresent(), "IPv6 链路本地不可达");
        assertFalse(LanAddresses.useableHost(address("127.0.0.1")).isPresent(), "回环只有本机能连");
        assertFalse(LanAddresses.useableHost(address("::1")).isPresent(), "IPv6 回环同样只有本机能连");
        assertFalse(LanAddresses.useableHost(address("0.0.0.0")).isPresent(), "未指定地址不是可达目标");
        assertFalse(LanAddresses.useableHost(address("224.0.0.1")).isPresent(), "组播地址不是连接目标");
        assertFalse(LanAddresses.useableHost(null).isPresent(), "缺失地址视为不可用");
    }

    @Test
    @DisplayName("LA-4 全局 IPv6 通过，且带方括号，前端接 :port 就是合法 URL")
    void globalIpv6PassesWithBrackets() throws Exception {
        InetAddress address = address("2408:8207:1234:5678:9abc:def0:1234:5678");

        Optional<String> host = LanAddresses.useableHost(address);

        assertTrue(host.isPresent(), "IPv6-only 环境必须能列出地址，否则界面是空的");
        String value = host.orElseThrow();
        assertTrue(value.startsWith("[") && value.endsWith("]"), "IPv6 host 必须带方括号，实际: " + value);
        // 前端就是 `http://${address}:${port}` 这样拼：能被 URI 解析且 authority 正确才算真的可用。
        URI url = URI.create("http://" + value + ":8080/");
        assertEquals(value + ":8080", url.getRawAuthority(), "拼接后的 URL 必须还原出该地址与端口");
        assertEquals(8080, url.getPort(), "端口必须被解析成端口，而不是被当成路径的一部分");
    }

    @Test
    @DisplayName("LA-5 只保留出网网卡上的地址，虚拟网卡一并排除")
    void onlyTheRoutedNicIsSelected() throws UnknownHostException {
        // 实测本机网卡集合的形状：WLAN 是真机网卡，另外三张是 VMware 与 WSL 的虚拟网卡。
        List<LanAddresses.Nic> nics = List.of(
                new LanAddresses.Nic("wlan", List.of(address("192.168.5.191"), address("fe80::1"))),
                new LanAddresses.Nic("vmnet1", List.of(address("192.168.214.1"))),
                new LanAddresses.Nic("vmnet8", List.of(address("192.168.100.1"))),
                new LanAddresses.Nic("wsl", List.of(address("172.21.80.1"))));

        List<String> hosts = LanAddresses.select(nics, "wlan", address("192.168.5.191"));

        assertEquals(List.of("192.168.5.191"), hosts,
                "虚拟网卡的地址手机连不上，一个都不该出现；链路本地地址同样被拒");
    }

    @Test
    @DisplayName("LA-6 没有默认路由时退化为全部语义可用地址，界面不至于空着")
    void withoutARouteEveryReachableAddressIsKept() throws UnknownHostException {
        List<LanAddresses.Nic> nics = List.of(
                new LanAddresses.Nic("wlan", List.of(address("192.168.5.191"))),
                new LanAddresses.Nic("vmnet8", List.of(address("192.168.100.1"))));

        assertEquals(List.of("192.168.5.191", "192.168.100.1"), LanAddresses.select(nics, null, null),
                "离线时没有出网网卡可依，列出全部可用地址是合理兜底");
    }

    @Test
    @DisplayName("LA-7 出网地址排第一，即使它不在枚举顺序的最前面")
    void routedAddressComesFirst() throws UnknownHostException {
        List<LanAddresses.Nic> nics = List.of(
                new LanAddresses.Nic("lan", List.of(address("192.168.5.191"), address("192.168.5.192"))));

        List<String> hosts = LanAddresses.select(nics, "lan", address("192.168.5.192"));

        assertEquals(List.of("192.168.5.192", "192.168.5.191"), hosts, "界面默认显示第一个地址");
    }
}
