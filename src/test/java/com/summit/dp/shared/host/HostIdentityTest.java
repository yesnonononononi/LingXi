package com.summit.dp.shared.host;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 机器标识：客户端拿它和后端比对来判断同机，取不到就会静默降级成云端模式，
 * 所以「当前平台能算出来」必须是一条能红的断言。
 */
class HostIdentityTest {

    @Test
    void producesStableShortFingerprintOnSupportedPlatform() {
        HostIdentity identity = new HostIdentity();
        String id = identity.id();

        assertNotNull(id, "本机取不到机器标识，同机判定会整体降级为云端模式");
        assertEquals(16, id.length());
        assertTrue(id.matches("[0-9a-f]{16}"), "对外只暴露哈希前缀，不得输出原始机器 GUID");
        assertEquals(id, identity.id(), "同一进程内必须复用缓存值");
    }

    @Test
    void fingerprintMatchesSharedVector() {
        // 固定向量与前端 tests/hostIdentity.test.cjs 同步：两侧算法必须得到同一个值。
        assertEquals("d1bfaf4aff653cb2", HostIdentity.fingerprint(" 3f2504e0-4f89-11d3-9a0c-0305e82c3301 "));
    }
}
