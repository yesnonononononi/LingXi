package com.summit.dp.instruction.application.port;

/**
 * 用户级长期记忆正文来源：预测装配要从里面抽偏好短条目，但不该直接摸记忆文件的落盘细节。
 *
 * <p>实现由记忆模块提供（跨模块按端口倒置依赖，与 {@code PendingInputProbe} 同一路数）。</p>
 */
public interface UserMemoryProbe {

    /** 读取跨项目用户级长期记忆全文；文件不存在或不可读时返回空串。 */
    String read();
}
