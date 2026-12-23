package com.summit.lx.ssh.domain.model;

/**
 * 一次探测的结论。
 *
 * <p>失败也带回已经观测到的值（对端标识串、主机指纹），前端据此给出可执行的提示，
 * 而不是笼统地说一句「连不上」。</p>
 */
public record SshProbeResult(
        SshTarget target,
        String banner,
        String hostKeyFingerprint,
        HostKeyStatus hostKeyStatus,
        Failure failure,
        long elapsedMillis) {

    /** 主机指纹与 {@code ~/.ssh/known_hosts} 的比对结果。 */
    public enum HostKeyStatus {
        /** 没走到密钥交换，谈不上比对。 */
        NOT_REACHED,
        /** 与 known_hosts 记录一致。 */
        MATCHED,
        /** known_hosts 里没有这台主机。 */
        UNKNOWN,
        /** known_hosts 有这台主机的记录，但 key 对不上：主机 key 变了。 */
        MISMATCH
    }

    /** 失败原因的机器可读码：前端按它选错误提示，消息只负责给用户看。 */
    public enum FailureCode {
        PROXY_JUMP_UNSUPPORTED,
        DNS_FAILED,
        CONNECT_TIMEOUT,
        CONNECT_REFUSED,
        CONNECT_FAILED,
        HANDSHAKE_TIMEOUT,
        HANDSHAKE_FAILED,
        HOST_KEY_UNKNOWN,
        HOST_KEY_MISMATCH,
        NO_IDENTITY,
        AUTH_TIMEOUT,
        AUTH_FAILED
    }

    public record Failure(FailureCode code, String message) {
    }

    /** 探测是否通过：判据只有 {@code failure} 为空。 */
    public boolean ready() {
        return failure == null;
    }
}
