package com.summit.lx.remote.application;

import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 设备展示名的清洗与长度口径。
 *
 * <p>宿主按「去控制字符 → 截到 32 个字符」发名，这里的判据必须与它一致：长度按 Unicode 码点计，
 * 否则含 emoji 的合法名字会被判成超长。</p>
 */
class RemoteDeviceNameTest {

    @Test
    @DisplayName("DN-1 控制字符与首尾空白在判长前先清掉")
    void stripsControlCharactersAndPadding() {
        assertEquals("我的电脑", RemoteDeviceService.normalizeName("\t 我的电脑 \n"));
    }

    @Test
    @DisplayName("DN-2 空名直接拒绝，且区分于超长")
    void rejectsBlankName() {
        ClientException blank = assertThrows(ClientException.class,
                () -> RemoteDeviceService.normalizeName(" \t\n "));
        assertEquals("设备名不能为空", blank.getMessage());
        assertThrows(ClientException.class, () -> RemoteDeviceService.normalizeName(null));
    }

    @Test
    @DisplayName("DN-3 32 个字符是上限，按码点计：占两个 UTF-16 单元的 emoji 也算一个")
    void countsCodePoints() {
        assertEquals(32, RemoteDeviceService.normalizeName("电".repeat(32)).length());
        assertEquals(32, RemoteDeviceService.normalizeName("🙂".repeat(32)).codePointCount(0, 64));

        ClientException tooLong = assertThrows(ClientException.class,
                () -> RemoteDeviceService.normalizeName("电".repeat(33)));
        assertEquals("设备名不能超过 32 个字符", tooLong.getMessage());
    }
}
