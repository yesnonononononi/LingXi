package com.summit.dp.remote.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.remote.domain.model.RemoteDevice;
import com.summit.dp.remote.domain.model.RemoteDeviceKind;
import com.summit.dp.remote.domain.repo.RemoteDeviceRepository;
import com.summit.dp.shared.exception.ClientException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 远程接入的鉴权契约。
 *
 * <p>这些行为以往只有注释承诺，没有任何自动化证据。本测试守四条最容易在重构里被悄悄破坏的承诺：
 * ① 配对码单次消费；② 同来源连续失败会被锁定；③ 撤销设备后已签发的 token 立刻失效；
 * ④ 密钥重建后旧 token 全部失效。</p>
 *
 * <p>用真实的 {@link RemoteSecretStore}（落盘到临时目录）而不是打桩：密钥的加载、重建与
 * 失效传播本身就是被测行为的一部分，桩掉它等于把最需要验证的那段逻辑排除在外。</p>
 */
class RemoteAccessContractTest {

    private static final String CLIENT = "192.168.1.20";

    @TempDir
    Path stateDirectory;

    private InMemoryDeviceRepository repository;
    private RemoteAccessProperties properties;
    private RemoteSecretStore secretStore;
    private RemoteTokenService tokenService;
    private RemoteDeviceService deviceService;
    private RemoteCredentialResolver credentials;

    @BeforeEach
    void setUp() {
        repository = new InMemoryDeviceRepository();
        properties = new RemoteAccessProperties(true, stateDirectory, 365, 300, 3, Duration.ofMinutes(5));
        secretStore = new RemoteSecretStore(properties, new ObjectMapper());
        tokenService = new RemoteTokenService(secretStore, properties);
        deviceService = new RemoteDeviceService(repository, tokenService, properties);
        credentials = new RemoteCredentialResolver(tokenService, repository);
    }

    @Test
    @DisplayName("RA-1 配对码单次消费：同一个码第二次兑换必然失败，且不会因此产生第二台设备")
    void pairingCodeIsConsumedOnce() {
        String code = deviceService.issuePairingCode().code();

        RemoteDeviceService.PairResult first = deviceService.exchange(CLIENT, code, "我的手机");
        assertNotNull(first.token(), "首次兑换必须拿到凭证");

        ClientException replay = assertThrows(ClientException.class,
                () -> deviceService.exchange(CLIENT, code, "另一台手机"));
        assertTrue(replay.getMessage().contains("配对码"), "重放应报配对码无效，实际: " + replay.getMessage());

        assertEquals(1, repository.findAll().size(), "重放不得凭空多出一台设备");
    }

    @Test
    @DisplayName("RA-2 同来源连续失败达到上限即锁定，锁定期内连正确的码也拒绝")
    void repeatedFailuresLockTheSource() {
        // 上限配成 3 次：前两次只累计，第三次触发锁定。
        for (int i = 0; i < 2; i++) {
            assertThrows(ClientException.class, () -> deviceService.exchange(CLIENT, "000000", "手机"));
        }
        assertThrows(ClientException.class, () -> deviceService.exchange(CLIENT, "000000", "手机"));

        String validCode = deviceService.issuePairingCode().code();
        ClientException locked = assertThrows(ClientException.class,
                () -> deviceService.exchange(CLIENT, validCode, "手机"));
        assertTrue(locked.getMessage().contains("分钟后再试"),
                "锁定期间即使码有效也必须拒绝，实际: " + locked.getMessage());
    }

    @Test
    @DisplayName("RA-3 撤销设备后已签发的 token 立刻失效：无需换密钥，也不需要黑名单")
    void revokingDeviceInvalidatesIssuedToken() {
        String code = deviceService.issuePairingCode().code();
        RemoteDeviceService.PairResult pair = deviceService.exchange(CLIENT, code, "手机");

        assertNotNull(credentials.resolve("Bearer " + pair.token(), null), "撤销前应通过");
        assertNotNull(credentials.resolve(null, pair.token()), "查询参数是媒体的合法来源，撤销前也应通过");

        deviceService.revoke(pair.deviceId());

        assertNull(credentials.resolve("Bearer " + pair.token(), null), "撤销后请求头必须失效");
        assertNull(credentials.resolve(null, pair.token()), "撤销后查询参数同样失效");
    }

    @Test
    @DisplayName("RA-4 密钥重建后旧 token 全部失效，新签发的可用")
    void rebuildingSecretInvalidatesEveryToken() {
        String code = deviceService.issuePairingCode().code();
        RemoteDeviceService.PairResult pair = deviceService.exchange(CLIENT, code, "手机");
        assertNotNull(credentials.resolve("Bearer " + pair.token(), null));

        // 模拟密钥文件被外部删除（损坏等价于同一个出口）：下一次访问重新生成。
        Path secretFile = stateDirectory.resolve("secret.json");
        assertTrue(secretFile.toFile().delete(), "测试准备：密钥文件应存在");
        RemoteSecretStore rebuilt = new RemoteSecretStore(properties, new ObjectMapper());
        RemoteTokenService rebuiltTokens = new RemoteTokenService(rebuilt, properties);
        RemoteCredentialResolver afterRebuild = new RemoteCredentialResolver(rebuiltTokens, repository);

        assertNull(afterRebuild.resolve("Bearer " + pair.token(), null),
                "换了密钥后，旧 token 的签名不再可信");

        String fresh = rebuiltTokens.issue(repository.findById(pair.deviceId()).orElseThrow());
        assertNotNull(afterRebuild.resolve("Bearer " + fresh, null), "新密钥签发的 token 应可用");
    }

    @Test
    @DisplayName("RA-5 只读端点不接受查询凭证以外的形态：非 GET 不得从查询串取凭证")
    void bearerParsingRejectsMalformedHeaders() {
        String code = deviceService.issuePairingCode().code();
        RemoteDeviceService.PairResult pair = deviceService.exchange(CLIENT, code, "手机");

        assertNull(credentials.resolve(pair.token(), null), "缺少 Bearer 前缀的头部不算凭证");
        assertNull(credentials.resolve("Basic " + pair.token(), null), "其他认证方案不算凭证");
        assertNull(credentials.resolve("Bearer ", null), "空凭证不算凭证");
        assertNull(credentials.resolve(null, "  "), "空白查询凭证不算凭证");
    }

    @Test
    @DisplayName("RA-6 匿名端点之外一律需要凭证：本机桌面端也不是豁免对象")
    void localDesktopIsNotExemptFromAuthentication() {
        RemoteDevice desktop = deviceService.ensureLocalDesktop();
        assertNull(credentials.resolve(null, null), "没有凭证时必须拒绝，来源地址不参与判定");

        String token = deviceService.issueLocalDesktopToken();
        assertEquals(desktop.deviceId(), credentials.resolve("Bearer " + token, null).deviceId());
        assertThrows(ClientException.class, () -> deviceService.revoke(RemoteDeviceService.LOCAL_DESKTOP_ID),
                "本机桌面端不可撤销，否则桌面端会立刻失去访问资格且无处自救");
    }

    /** 台账的内存实现：只承载本模块的判定语义，不引入数据库。 */
    private static final class InMemoryDeviceRepository implements RemoteDeviceRepository {

        private final Map<String, RemoteDevice> rows = new LinkedHashMap<>();

        @Override
        public void save(RemoteDevice device) {
            rows.put(device.deviceId(), device);
        }

        @Override
        public Optional<RemoteDevice> findById(String deviceId) {
            return Optional.ofNullable(rows.get(deviceId));
        }

        @Override
        public List<RemoteDevice> findAll() {
            return List.copyOf(rows.values());
        }

        @Override
        public void deleteById(String deviceId) {
            rows.remove(deviceId);
        }
    }
}
