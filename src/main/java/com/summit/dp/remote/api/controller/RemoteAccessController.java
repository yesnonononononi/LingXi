package com.summit.dp.remote.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.remote.application.RemoteBootstrapCodes;
import com.summit.dp.remote.application.RemoteCredentialResolver;
import com.summit.dp.remote.application.RemoteDeviceService;
import com.summit.dp.remote.application.LanAddresses;
import com.summit.dp.remote.domain.model.RemoteDevice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.net.SocketException;
import java.time.Instant;
import java.util.List;

/**
 * 远程接入的设备管理：接入码、设备台账与撤销。
 *
 * <p>本组接口全部需要凭证 —— 它们管理的是「谁能进来」，自己必须先在里面。
 * 匿名的接入动作在 {@link RemoteBootstrapController}。</p>
 */
@Slf4j
@RestController
@RequestMapping("/remote/pairing")
@Tag(name = "远程接入接口", description = "设备接入码、设备台账与撤销")
public class RemoteAccessController {

    private final RemoteDeviceService deviceService;
    private final RemoteBootstrapCodes codes;

    public RemoteAccessController(RemoteDeviceService deviceService, RemoteBootstrapCodes codes) {
        this.deviceService = deviceService;
        this.codes = codes;
    }

    /**
     * 生成一次性接入码，并附上本机可供其他设备访问的局域网地址。
     *
     * <p>地址随码一起返回，是因为「码」与「连哪里」是同一个动作的两半：
     * 分成两次请求只会让用户在两个界面之间来回核对。</p>
     */
    @Operation(summary = "生成设备接入码")
    @PostMapping("/code")
    public Result<PairingCodeVO> createCode(HttpServletRequest request) {
        RemoteBootstrapCodes.Issued code = codes.issue();
        return Result.success(new PairingCodeVO(code.value(), code.expiresAt(),
                lanAddresses(), request.getServerPort()));
    }

    @Operation(summary = "已登记设备列表")
    @GetMapping("/devices")
    public Result<List<RemoteDeviceVO>> devices() {
        return Result.success(deviceService.devices().stream().map(RemoteDeviceVO::from).toList());
    }

    /** 撤销设备：撤销当前设备会被拒绝，否则本客户端立刻失去访问资格且无处自救。 */
    @Operation(summary = "撤销设备")
    @DeleteMapping("/devices/{deviceId}")
    public Result<Void> revoke(@PathVariable String deviceId,
                               @RequestAttribute(name = RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE,
                                       required = false) String callerDeviceId) {
        deviceService.revoke(deviceId, callerDeviceId);
        return Result.success();
    }

    /**
     * 本机可供其他设备访问的地址：对端要连的就是其中之一。
     *
     * <p>判据全部收敛在 {@link LanAddresses} 里，这里只负责把枚举失败降级成提示文案 ——
     * 地址只是提示，枚举不出来不该让接入本身失败。</p>
     */
    private static List<String> lanAddresses() {
        try {
            return LanAddresses.collect();
        } catch (SocketException e) {
            log.warn("枚举局域网地址失败，界面将只显示端口: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 接入码与可达地址。
     *
     * @param code      6 位数字
     * @param expiresAt 过期时刻
     * @param addresses 对端可用的地址 host 形态（IPv6 已带方括号，直接拼 {@code :port} 即 URL）
     * @param port      后端端口
     */
    public record PairingCodeVO(String code, Instant expiresAt, List<String> addresses, int port) {
    }

    /**
     * 设备台账行。
     *
     * @param deviceId    设备标识
     * @param name        展示名
     * @param kind        设备类型
     * @param fingerprint 设备公钥指纹；旧台账行为空
     * @param createdAt   登记时刻
     */
    public record RemoteDeviceVO(String deviceId, String name, String kind, String fingerprint, Instant createdAt) {
        static RemoteDeviceVO from(RemoteDevice device) {
            return new RemoteDeviceVO(device.deviceId(), device.name(), device.kind().name(),
                    device.fingerprint(), device.createdAt());
        }
    }
}
