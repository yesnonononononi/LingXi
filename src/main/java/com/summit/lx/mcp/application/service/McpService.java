package com.summit.lx.mcp.application.service;

import com.summit.core.conf.McpConfig;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.mcp.application.command.McpCommand;
import com.summit.lx.mcp.application.vo.McpConnectionStateVO;
import com.summit.lx.mcp.application.vo.McpConnectionVO;
import com.summit.lx.mcp.application.vo.McpOAuthStateVO;
import com.summit.lx.mcp.application.vo.McpVO;

import java.util.Collection;
import java.util.List;

/**
 * Mcp 应用层服务接口。
 *
 * <p>除标准 CRUD 外，额外提供 {@link #currentConfig()}：把库中<b>启用</b>的 MCP 服务
 * 组装成框架侧 {@link McpConfig}，供工具筛选和运行配置版本归档使用。
 * 这是本模块与框架侧 {@code McpScope} 的唯一契约面。</p>
 */
public interface McpService {
    Result<McpVO> findById(Long id);

    Result<PageResult<McpVO>> findPage(Integer page, Integer pageSize);

    Result<Void> add(McpCommand command);

    Result<McpConnectionVO> connect(McpCommand command);

    Result<Void> update(McpCommand command);

    Result<Void> delById(Long id);

    /** 桌面宿主专用幂等注册/刷新（强制 `SOURCE_HOST`）。 */
    Result<McpVO> registerHost(McpCommand command);

    /** 桌面宿主专用注销（仅允许删除 `SOURCE_HOST` 记录）。 */
    Result<Void> unregisterHost(Long id);

    Result<List<McpVO>> queryIn(Collection<Long> ids);

    /** 强制重建已保存服务的共享连接，返回重建后的状态。 */
    Result<McpConnectionStateVO> reconnect(Long id);

    /** 批量查询共享连接状态，按库中存在的 id 返回；ids 为空返回空列表。 */
    Result<List<McpConnectionStateVO>> listStates(Collection<Long> ids);

    /**
     * 为已保存的服务发起 OAuth 授权。
     *
     * @return 需要在浏览器里打开的授权地址
     */
    Result<String> authorize(Long id);

    /**
     * 为尚未保存的表单配置发起 OAuth 授权（新增/编辑时先授权再落库）。
     *
     * @return 需要在浏览器里打开的授权地址
     */
    Result<String> authorizeDraft(McpCommand command);

    /** 查询授权进度，供界面轮询；服务名缺失或从未授权时状态为 null。 */
    Result<McpOAuthStateVO> oauthState(Long id);

    /**
     * 组装当前生效的 MCP 配置快照。
     *
     * @return 无启用服务时返回 {@code null}——框架侧按「无 MCP」处理，
     *         与返回空 {@code McpConfig} 语义一致，但少一次对象分配判断
     */
    McpConfig currentConfig();
}
