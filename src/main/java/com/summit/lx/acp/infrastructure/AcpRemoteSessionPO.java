package com.summit.lx.acp.infrastructure;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** acp_remote_session 表映射。 */
@Data
@TableName("acp_remote_session")
public class AcpRemoteSessionPO {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long ownerSessionId;
    private String peerKey;
    private String remoteSessionId;
    private String cwd;
    private LocalDateTime updatedAt;
}
