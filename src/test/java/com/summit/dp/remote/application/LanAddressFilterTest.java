package com.summit.dp.remote.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「手机能不能连」的地址判据。
 *
 * <p>用字面量地址构造 {@link InetAddress}（不走 DNS），每条用例对应本机上真实存在过的一种网卡地址：
 * WLAN 与 Tailscale 可用，Mihomo TUN 的 fake-ip、WSL、VMware、链路本地地址都连不上。
 * 判据一旦退化回「排除回环就全列出来」，这里会立刻变红。</p>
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
        assertTrue(LanAddresses.useable(address("100.118.113.23")), "Tailscale 的 CGNAT 地址同样可用");
    }

    @Test
    @DisplayName("LA-2 代理 TUN 的 fake-ip 段被拒：198.18.0.0/15 是 RFC 2544 基准测试段")
    void proxyFakeIpRangeIsRejected() throws UnknownHostException {
        assertFalse(LanAddresses.useable(address("198.18.0.1")), "Mihomo TUN 的 fake-ip 地址不可路由");
        assertFalse(LanAddresses.useable(address("198.19.255.254")), "/15 的另一半同样要拒");
    }

    @Test
    @DisplayName("LA-3 链路本地、回环、未指定、组播一律被拒")
    void unreachableAddressesAreRejected() throws UnknownHostException {
        assertFalse(LanAddresses.useable(address("169.254.10.20")), "IPv4 链路本地不可达");
        assertFalse(LanAddresses.useable(address("fe80::1")), "IPv6 链路本地在 Web 运行时不可达");
        assertFalse(LanAddresses.useable(address("127.0.0.1")), "回环只有本机能连");
        assertFalse(LanAddresses.useable(address("::1")), "IPv6 回环同样只有本机能连");
        assertFalse(LanAddresses.useable(address("0.0.0.0")), "未指定地址不是可达目标");
        assertFalse(LanAddresses.useable(address("224.0.0.1")), "组播地址不是连接目标");
        assertFalse(LanAddresses.useable(null), "缺失地址视为不可用");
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
}
