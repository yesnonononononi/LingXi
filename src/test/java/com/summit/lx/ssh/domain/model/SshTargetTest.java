package com.summit.lx.ssh.domain.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SshTargetTest {

    @Test
    void bareHostFallsBackToPort22AndNoUser() {
        SshTarget target = SshTarget.parse(" example.com ");

        assertEquals("example.com", target.host());
        assertEquals(22, target.port());
        assertNull(target.user());
    }

    @Test
    void userAndPortAreSplitOut() {
        SshTarget target = SshTarget.parse("root@example.com:2222");

        assertEquals("root", target.user());
        assertEquals("example.com", target.host());
        assertEquals(2222, target.port());
    }

    @Test
    void bracketedIpv6CarriesPortAndBareIpv6IsHostOnly() {
        SshTarget bracketed = SshTarget.parse("ops@[::1]:2200");
        assertEquals("::1", bracketed.host());
        assertEquals(2200, bracketed.port());
        assertEquals("ops", bracketed.user());

        SshTarget bare = SshTarget.parse("::1");
        assertEquals("::1", bare.host());
        assertEquals(22, bare.port());

        SshTarget full = SshTarget.parse("2001:db8:0:0:0:0:0:1");
        assertEquals("2001:db8:0:0:0:0:0:1", full.host());
        assertEquals(22, full.port());
    }

    @Test
    void malformedTargetsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("   "));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("@example.com"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("example.com:0"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("example.com:70000"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("example.com:abc"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("example.com:"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("example.com:22:33"));
        assertThrows(IllegalArgumentException.class, () -> SshTarget.parse("[::1:22"));
    }
}
