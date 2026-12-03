package com.summit.dp.remote.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.remote.application.RemoteDeviceService;
import com.summit.dp.remote.domain.model.RemoteDevice;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import lombok.extern.slf4j.Slf4j;

/**
 * 远程接入入口：配对码、设备台账与撤销。
 *
 * <p>本组接口里只有 {@code /exchange} 是匿名的（手机此时还没有 token），其余全部走统一鉴权。</p>
 */
@Slf4j
@RestController
@RequestMapping("/remote/pairing")
@Tag(name = "远程接入接口", description = "配对码、设备台账与撤销")
public class RemoteAccessController {

    private final RemoteDeviceService deviceService;

    public RemoteAccessController(RemoteDeviceService deviceService) {
        this.deviceService = deviceService;
    }

    /**
     * 生成一次性配对码，并附上本机可供手机访问的局域网地址。
     *
     * <p>地址随码一起返回，是因为「码」与「连哪里」是同一个动作的两半：
     * 分成两次请求只会让用户在两个界面之间来回核对。</p>
     */
    @Operation(summary = "生成配对码")
    @PostMapping("/code")
    public Result<PairingCodeVO> createCode(HttpServletRequest request) {
        RemoteDeviceService.PairingCode code = deviceService.issuePairingCode();
        return Result.success(new PairingCodeVO(code.code(), code.expiresAt(),
                lanAddresses(), request.getServerPort()));
    }

    /** 手机端用配对码换 token。 */
    @Operation(summary = "配对码换取访问凭证")
    @PostMapping("/exchange")
    public Result<RemoteDeviceService.PairResult> exchange(@RequestBody PairRequest request,
                                                          HttpServletRequest httpRequest) {
        return Result.success(deviceService.exchange(httpRequest.getRemoteAddr(),
                request.code(), request.deviceName()));
    }

    @Operation(summary = "已配对设备列表")
    @GetMapping("/devices")
    public Result<List<RemoteDeviceVO>> devices() {
        return Result.success(deviceService.devices().stream().map(RemoteDeviceVO::from).toList());
    }

    @Operation(summary = "撤销设备")
    @DeleteMapping("/devices/{deviceId}")
    public Result<Void> revoke(@PathVariable String deviceId) {
        deviceService.revoke(deviceId);
        return Result.success();
    }

    /** 本机非回环 IPv4 地址：手机要连的就是其中之一。枚举失败只影响提示文案，不影响配对本身。 */
    private static List<String> lanAddresses() {
        List<String> addresses = new ArrayList<>();
        try {
            for (NetworkInterface networkInterface : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        addresses.add(address.getHostAddress());
                    }
                }
            }
        } catch (SocketException e) {
            log.warn("枚举局域网地址失败，界面将只显示端口: {}", e.getMessage());
        }
        return addresses;
    }

    /**
     * 配对码与可达地址。
     *
     * @param code      6 位数字
     * @param expiresAt 过期时刻
     * @param addresses 本机非回环 IPv4 地址
     * @param port      后端端口
     */
    public record PairingCodeVO(String code, Instant expiresAt, List<String> addresses, int port) {
    }

    /**
     * 配对请求。
     *
     * @param code       电脑端展示的 6 位码
     * @param deviceName 这台设备的展示名
     */
    public record PairRequest(String code, String deviceName) {
    }

    /**
     * 设备台账行。
     *
     * @param deviceId  设备标识
     * @param name      展示名
     * @param kind      设备类型
     * @param createdAt 登记时刻
     */
    public record RemoteDeviceVO(String deviceId, String name, String kind, Instant createdAt) {
        static RemoteDeviceVO from(RemoteDevice device) {
            return new RemoteDeviceVO(device.deviceId(), device.name(), device.kind().name(), device.createdAt());
        }
    }
}
