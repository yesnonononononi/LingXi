package com.summit.lx.remote.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.model.RemoteDeviceKind;
import com.summit.lx.remote.domain.repo.RemoteDeviceRepository;
import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 远程接入的信任契约。
 *
 * <p>模型参照 SSH：设备自持私钥，服务器只存公钥；首次接入靠一次性接入码；
 * 之后每次换令牌都对一次性挑战串签名；后端身份由签署密钥指纹固定。</p>
 *
 * <p>这些行为只靠注释承诺的话，任何一次重构都能悄悄丢掉其中一条且不报错。因此这里守的是
 * 六条<b>一旦破了就等于鉴权失效</b>的承诺：接入码单次消费、失败锁定、撤销立即生效、
 * 签署密钥重建后旧令牌全失效、挑战串不可重放、跨后端令牌不互认。</p>
 *
 * <p>用真实的 {@link RemoteSigningKeyStore}（落盘到临时目录）而不是打桩：密钥的加载、
 * 重建与失效传播本身就是被测行为。</p>
 */
class RemoteAccessContractTest {

    private static final String CLIENT = "192.168.1.20";

    @TempDir
    Path stateDirectory;

    private InMemoryDeviceRepository repository;
    private RemoteAccessProperties properties;
    private RemoteSigningKeyStore signingKeys;
    private RemoteTokenService tokenService;
    private RemoteInstance instance;
    private RemoteBootstrapCodes codes;
    private MutableClock clock;
    private RemoteBootstrapService bootstrap;
    private RemoteCredentialResolver credentials;
    private final List<Object> publishedEvents = new ArrayList<>();

    @BeforeEach
    void setUp() {
        repository = new InMemoryDeviceRepository();
        properties = new RemoteAccessProperties(true, stateDirectory, Duration.ofDays(1), 300, 60, 3,
                Duration.ofMinutes(5));
        signingKeys = new RemoteSigningKeyStore(properties, new ObjectMapper());
        instance = new RemoteInstance(properties, new ObjectMapper());
        tokenService = new RemoteTokenService(signingKeys, instance, properties);
        RemoteDeviceService deviceService = new RemoteDeviceService(repository, publishedEvents::add);
        codes = new RemoteBootstrapCodes(properties);
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        bootstrap = new RemoteBootstrapService(deviceService, codes, new RemoteChallengeService(properties, clock),
                tokenService, instance, signingKeys, new RemoteAttemptLimiter(properties, clock));
        credentials = new RemoteCredentialResolver(tokenService, repository, new WsTicketService());
    }

    @Test
    @DisplayName("RA-1 接入码单次消费：同一个码第二次接入必然失败，且不会因此多出一台设备")
    void bootstrapCodeIsConsumedOnce() {
        KeyPair first = ed25519();
        String code = codes.issue().value();

        RemoteBootstrapService.BootstrapResult result = bootstrap.bootstrap(CLIENT, code, "我的电脑", "DESKTOP",
                publicKey(first));
        assertNotNull(result.token(), "首次接入必须拿到凭证");

        ClientException replay = assertThrows(ClientException.class,
                () -> bootstrap.bootstrap(CLIENT, code, "另一台电脑", "DESKTOP", publicKey(ed25519())));
        assertTrue(replay.getMessage().contains("接入码"), "重放应报接入码无效，实际: " + replay.getMessage());

        assertEquals(1, repository.findAll().size(), "重放不得凭空多出一台设备");
    }

    @Test
    @DisplayName("RA-2 同来源连续失败达到上限即锁定，锁定期内连正确的码也拒绝")
    void repeatedFailuresLockTheSource() {
        for (int i = 0; i < 3; i++) {
            assertThrows(ClientException.class,
                    () -> bootstrap.bootstrap(CLIENT, "000000", "电脑", "DESKTOP", publicKey(ed25519())));
        }

        String validCode = codes.issue().value();
        ClientException locked = assertThrows(ClientException.class,
                () -> bootstrap.bootstrap(CLIENT, validCode, "电脑", "DESKTOP", publicKey(ed25519())));
        assertTrue(locked.getMessage().contains("分钟后再试"),
                "锁定期间即使码有效也必须拒绝，实际: " + locked.getMessage());
    }

    @Test
    @DisplayName("RA-3 撤销设备后已签发的 token 立刻失效：无需换密钥，也不需要黑名单")
    void revokingDeviceInvalidatesIssuedToken() {
        KeyPair pair = ed25519();
        RemoteBootstrapService.BootstrapResult result = bootstrap(pair, "手机", "MOBILE");

        assertNotNull(credentials.resolve("Bearer " + result.token(), null), "撤销前应通过");
        assertNotNull(credentials.resolve(null, result.token()), "查询参数是媒体的合法来源，撤销前也应通过");

        new RemoteDeviceService(repository, publishedEvents::add).revoke(result.deviceId(), "someone-else");

        assertNull(credentials.resolve("Bearer " + result.token(), null), "撤销后请求头必须失效");
        assertNull(credentials.resolve(null, result.token()), "撤销后查询参数同样失效");
    }

    @Test
    @DisplayName("RA-9 同一把设备密钥重新接入沿用原 deviceId，并刷新台账展示名")
    void reRegisteringSameKeyReusesRegisteredDevice() {
        KeyPair pair = ed25519();
        RemoteBootstrapService.BootstrapResult first = bootstrap(pair, "旧名字", "DESKTOP");

        RemoteBootstrapService.BootstrapResult second = bootstrap(pair, "本机桌面端", "DESKTOP");

        assertEquals(first.deviceId(), second.deviceId(), "同一把公钥必须复用台账行，否则客户端拿不到可用身份");
        assertEquals(1, repository.findAll().size(), "重新接入不得多出一行");
        assertEquals("本机桌面端", repository.findById(second.deviceId()).orElseThrow().name(),
                "重新接入必须把展示名写回台账");
        assertNotNull(credentials.resolve("Bearer " + second.token(), null), "重新接入后必须能直接连");
    }

    @Test
    @DisplayName("RA-12 握手同样受限流保护：连续失败达上限后锁定，而不是无限次试签名")
    void handshakeAttemptsAreLimited() {
        KeyPair pair = ed25519();
        String deviceId = bootstrap(pair, "手机", "MOBILE").deviceId();

        for (int i = 0; i < 3; i++) {
            String challenge = bootstrap.challenge(CLIENT, deviceId).value();
            assertThrows(ClientException.class,
                    () -> bootstrap.handshake(CLIENT, deviceId, challenge, signRaw(pair, challenge)));
        }

        ClientException challengeLocked = assertThrows(ClientException.class,
                () -> bootstrap.challenge(CLIENT, deviceId));
        assertTrue(challengeLocked.getMessage().contains("分钟后再试"),
                "锁定期内挑战申请也必须拒绝，实际: " + challengeLocked.getMessage());

        ClientException locked = assertThrows(ClientException.class,
                () -> bootstrap.handshake(CLIENT, deviceId, "any-challenge", sign(pair, deviceId, "any-challenge")));
        assertTrue(locked.getMessage().contains("分钟后再试"),
                "锁定期内即使签名正确也必须拒绝，实际: " + locked.getMessage());
    }

    @Test
    @DisplayName("RA-13 一次成功即清零计数：正常客户端不会被历史失败攒到锁定")
    void successClearsAttemptBudget() {
        KeyPair pair = ed25519();
        String deviceId = bootstrap(pair, "手机", "MOBILE").deviceId();

        for (int i = 0; i < 2; i++) {
            String challenge = bootstrap.challenge(CLIENT, deviceId).value();
            assertThrows(ClientException.class,
                    () -> bootstrap.handshake(CLIENT, deviceId, challenge, signRaw(pair, challenge)));
        }
        String challenge = bootstrap.challenge(CLIENT, deviceId).value();
        assertNotNull(bootstrap.handshake(CLIENT, deviceId, challenge, sign(pair, deviceId, challenge)).token(),
                "前两次失败不应防碍正常握手");

        for (int i = 0; i < 2; i++) {
            String next = bootstrap.challenge(CLIENT, deviceId).value();
            ClientException failure = assertThrows(ClientException.class,
                    () -> bootstrap.handshake(CLIENT, deviceId, next, signRaw(pair, next)));
            assertFalse(failure.getMessage().contains("分钟后再试"),
                    "成功一次必须清零计数，实际: " + failure.getMessage());
        }
    }

    @Test
    @DisplayName("RA-10 只对裸挑战串签名换不到令牌：签名原文必须绑定后端身份与设备标识")
    void signatureOverRawChallengeIsRejected() {
        KeyPair pair = ed25519();
        String deviceId = bootstrap(pair, "手机", "MOBILE").deviceId();
        String challenge = bootstrap.challenge(CLIENT, deviceId).value();

        ClientException rejected = assertThrows(ClientException.class,
                () -> bootstrap.handshake(CLIENT, deviceId, challenge, signRaw(pair, challenge)));
        assertTrue(rejected.getMessage().contains("握手失败"), "实际: " + rejected.getMessage());
    }

    @Test
    @DisplayName("RA-11 撤销设备会发出通知：推送通道据此掐断该设备已建立的长连接")
    void revokeNotifiesConnectionOwners() {
        String deviceId = bootstrap(ed25519(), "手机", "MOBILE").deviceId();
        publishedEvents.clear();

        new RemoteDeviceService(repository, publishedEvents::add).revoke(deviceId, "someone-else");

        assertEquals(List.of(new RemoteDeviceRevoked(deviceId)), publishedEvents, "撤销必须通知到连接层");
    }

    @Test
    @DisplayName("RA-4 签署密钥重建后旧 token 全部失效，且后端指纹随之变化")
    void rebuildingSigningKeyInvalidatesEveryTokenAndChangesFingerprint() {
        RemoteBootstrapService.BootstrapResult result = bootstrap(ed25519(), "手机", "MOBILE");
        assertNotNull(credentials.resolve("Bearer " + result.token(), null));
        String before = signingKeys.fingerprint();

        Path keyFile = stateDirectory.resolve("signing-key.json");
        assertTrue(keyFile.toFile().delete(), "测试准备：签署密钥文件应存在");
        RemoteSigningKeyStore rebuilt = new RemoteSigningKeyStore(properties, new ObjectMapper());
        RemoteTokenService rebuiltTokens = new RemoteTokenService(rebuilt,
                new RemoteInstance(properties, new ObjectMapper()), properties);
        RemoteCredentialResolver afterRebuild = new RemoteCredentialResolver(rebuiltTokens, repository, new WsTicketService());

        assertNull(afterRebuild.resolve("Bearer " + result.token(), null), "换了签署密钥后，旧 token 不再可信");
        assertNotEquals(before, rebuilt.fingerprint(), "指纹必须变化，客户端据此拒绝连接");
    }

    @Test
    @DisplayName("RA-5 只认 Bearer 前缀；其他认证方案与空凭证一律不算凭证")
    void bearerParsingRejectsMalformedHeaders() {
        RemoteBootstrapService.BootstrapResult result = bootstrap(ed25519(), "手机", "MOBILE");

        assertNull(credentials.resolve(result.token(), null), "缺少 Bearer 前缀的头部不算凭证");
        assertNull(credentials.resolve("Basic " + result.token(), null), "其他认证方案不算凭证");
        assertNull(credentials.resolve("Bearer ", null), "空凭证不算凭证");
        assertNull(credentials.resolve(null, "  "), "空白查询凭证不算凭证");
    }

    @Test
    @DisplayName("RA-6 挑战串一次性：同一份签名重放换不到第二张令牌")
    void challengeCannotBeReplayed() {
        KeyPair pair = ed25519();
        String deviceId = bootstrap(pair, "手机", "MOBILE").deviceId();

        String challenge = bootstrap.challenge(CLIENT, deviceId).value();
        String signature = sign(pair, deviceId, challenge);

        // 挑战串必须是真随机：同一次测试里两次申请的挑战串相同意味着它可被预测，防重放就失效了。
        assertNotEquals(challenge, bootstrap.challenge(CLIENT, deviceId).value(), "挑战串不得重复");

        RemoteBootstrapService.TokenResult first = bootstrap.handshake(CLIENT, deviceId, challenge, signature);
        assertNotNull(first.token(), "首次握手应拿到令牌");
        assertNotNull(credentials.resolve("Bearer " + first.token(), null), "新令牌应可用");

        ClientException replay = assertThrows(ClientException.class,
                () -> bootstrap.handshake(CLIENT, deviceId, challenge, signature));
        assertTrue(replay.getMessage().contains("挑战"), "重放应报挑战失效，实际: " + replay.getMessage());
    }

    @Test
    @DisplayName("RA-7 跨后端 token 不互认：A 签出的令牌在 B 上验不过，也无从猜出签名")
    void tokenFromAnotherBackendIsRejected() {
        RemoteBootstrapService.BootstrapResult result = bootstrap(ed25519(), "手机", "MOBILE");

        Path otherState = stateDirectory.resolve("another-backend");
        RemoteAccessProperties otherProperties = new RemoteAccessProperties(true, otherState,
                Duration.ofDays(1), 300, 60, 3, Duration.ofMinutes(5));
        RemoteTokenService otherTokens = new RemoteTokenService(
                new RemoteSigningKeyStore(otherProperties, new ObjectMapper()),
                new RemoteInstance(otherProperties, new ObjectMapper()), otherProperties);
        RemoteCredentialResolver other = new RemoteCredentialResolver(otherTokens, repository, new WsTicketService());

        assertNull(other.resolve("Bearer " + result.token(), null),
                "另一台后端没有这把签署密钥，令牌必须验不过");
    }

    @Test
    @DisplayName("RA-8 没有登记公钥的旧台账行换不到令牌：验签阶段就断了")
    void legacyRowWithoutPublicKeyCannotHandshake() {
        repository.save(new RemoteDevice("mobile-legacy", "旧手机", RemoteDeviceKind.MOBILE,
                null, null, java.time.Instant.now()));

        String challenge = bootstrap.challenge(CLIENT, "mobile-legacy").value();
        ClientException rejected = assertThrows(ClientException.class,
                () -> bootstrap.handshake(CLIENT, "mobile-legacy", challenge, sign(ed25519(), "mobile-legacy", challenge)));
        assertTrue(rejected.getMessage().contains("重新接入"), "应提示重新接入，实际: " + rejected.getMessage());
    }

    @Test
    @DisplayName("RA-14 锁定期满后自动恢复：计数重新从零算起，不得永久锁死")
    void lockExpiresAndResetsFailureBudget() {
        for (int i = 0; i < 3; i++) {
            assertThrows(ClientException.class,
                    () -> bootstrap.bootstrap(CLIENT, "000000", "电脑", "DESKTOP", publicKey(ed25519())));
        }
        String validCode = codes.issue().value();
        assertThrows(ClientException.class,
                () -> bootstrap.bootstrap(CLIENT, validCode, "电脑", "DESKTOP", publicKey(ed25519())));

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        // 锁期过后第一次错误不会立刻重新锁定，紧接着带正确码必须能恢复接入。
        assertThrows(ClientException.class,
                () -> bootstrap.bootstrap(CLIENT, "000000", "电脑", "DESKTOP", publicKey(ed25519())));
        RemoteBootstrapService.BootstrapResult recovered =
                bootstrap.bootstrap(CLIENT, validCode, "电脑", "DESKTOP", publicKey(ed25519()));
        assertNotNull(recovered.token(), "锁期满后必须可恢复接入");
    }

    @Test
    @DisplayName("RA-15 落库异常时接入码必须归还；并发用同一接入码时至多写入一条设备记录")
    void bootstrapCodeReleasesOnFailureAndAllowsOnlyOneWinnerConcurrently() throws Exception {
        String code = codes.issue().value();
        repository.failNextSave();
        assertThrows(RuntimeException.class,
                () -> bootstrap.bootstrap(CLIENT, code, "电脑", "DESKTOP", publicKey(ed25519())));
        assertEquals(0, repository.findAll().size(), "落库失败不得留下设备行");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String ip = "192.168.1." + (30 + i);
                KeyPair pair = ed25519();
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    try {
                        bootstrap.bootstrap(ip, code, "设备", "MOBILE", publicKey(pair));
                        return true;
                    } catch (ClientException e) {
                        assertTrue(e.getMessage().contains("接入码"), "落败方应报接入码无效，实际: " + e.getMessage());
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            int successes = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(5, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertEquals(1, successes, "同一个接入码并发请求只能有一个成功");
            assertEquals(1, repository.findAll().size(), "被拒方不得在台账留下孤儿行");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("RA-16 挑战端点按来源限额：单源打满自身配额后被拒，但不影响其他来源")
    void challengePerSourceQuotaProtectsGlobalTable() {
        for (int i = 0; i < 12; i++) {
            assertNotNull(bootstrap.challenge(CLIENT, "probe-" + i).value());
        }
        ClientException throttled = assertThrows(ClientException.class,
                () -> bootstrap.challenge(CLIENT, "probe-overflow"));
        assertTrue(throttled.getMessage().contains("过于频繁"), "实际: " + throttled.getMessage());

        assertNotNull(bootstrap.challenge("192.168.1.21", "legit-device").value(),
                "其他来源设备不得被单源刷挑战连累拒绝");
    }

    private RemoteBootstrapService.BootstrapResult bootstrap(KeyPair pair, String name, String kind) {
        return bootstrap.bootstrap(CLIENT, codes.issue().value(), name, kind, publicKey(pair));
    }

    private static KeyPair ed25519() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException("测试无法生成 Ed25519 密钥对", e);
        }
    }

    private static String publicKey(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    /** 按服务端口径签名：域前缀 + 后端身份 + 设备标识 + 挑战串。 */
    private String sign(KeyPair pair, String deviceId, String challenge) {
        return signRaw(pair, "lingxi-auth-v1\n" + instance.id() + "\n" + signingKeys.fingerprint() + "\n"
                + deviceId + "\n" + challenge);
    }

    private static String signRaw(KeyPair pair, String payload) {
        try {
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(pair.getPrivate());
            signer.update(payload.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            throw new IllegalStateException("测试无法签名", e);
        }
    }

    /** 可推进测试时钟：验证锁定期满后的恢复，不靠 Thread.sleep。 */
    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration delta) {
            current = current.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    /** 台账的内存实现：只承载本模块的判定语义，不引入数据库。 */
    private static final class InMemoryDeviceRepository implements RemoteDeviceRepository {

        private final Map<String, RemoteDevice> rows = new LinkedHashMap<>();
        private final AtomicInteger failSaves = new AtomicInteger();

        void failNextSave() {
            failSaves.incrementAndGet();
        }

        @Override
        public synchronized void save(RemoteDevice device) {
            if (failSaves.get() > 0 && failSaves.decrementAndGet() >= 0) {
                throw new IllegalStateException("模拟落库失败");
            }
            rows.put(device.deviceId(), device);
        }

        @Override
        public synchronized void update(RemoteDevice device) {
            rows.put(device.deviceId(), device);
        }

        @Override
        public synchronized Optional<RemoteDevice> findByFingerprint(String fingerprint) {
            return rows.values().stream().filter(device -> fingerprint.equals(device.fingerprint())).findFirst();
        }

        @Override
        public synchronized Optional<RemoteDevice> findById(String deviceId) {
            return Optional.ofNullable(rows.get(deviceId));
        }

        @Override
        public synchronized List<RemoteDevice> findAll() {
            return List.copyOf(rows.values());
        }

        @Override
        public synchronized void deleteById(String deviceId) {
            rows.remove(deviceId);
        }
    }
}
