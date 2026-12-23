package com.summit.lx.remote.application;

/**
 * 后端身份视图。
 *
 * @param instanceId  实例标识；客户端按它归档凭证
 * @param fingerprint 签署密钥指纹；客户端记入类似 known_hosts 的记录
 * @param hostId      本机机器标识（{@code null} 表示取不到）；客户端与自己的机器标识比较，
 *                    相等即说明后端就跑在这台机器上，文件选择器可以直接用本地目录框
 */
public record RemoteIdentity(String instanceId, String fingerprint, String hostId) {
}
