package com.summit.lx.model.application.service;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.core.conf.TextModelConfig;
import com.summit.lx.model.application.command.ModelConfigCommand;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.application.vo.ProviderModelGroupVO;
import com.summit.lx.model.application.vo.RuntimeModel;
import com.summit.lx.user_configs.application.vo.SettingsView;

import java.util.List;


public interface ModelService {
    /** 运行期保留原始凭据，不得从接口返回。仅文本模型可走这里，其余能力用自己的配置族。 */
    TextModelConfig runtimeConfig(Long id, SettingsView settings);

    /**
     * 旁路调用的连接：模型取旁路模型，思考强度按旁路设置的档位覆盖。
     *
     * <p>返回完整解析结果而不只是 {@code TextModelConfig}：旁路模型自己的动态请求头模板也要一路带到调用点，
     * 由调用方按本次调用的会话上下文 {@link RuntimeModel#renderRequestHeaders} 渲染后随请求下发。
     * 静态头已随连接冻结在 {@code TextModelConfig} 里，不需要再渲染。</p>
     *
     * <p>旁路设置没写思考强度时就是 {@link #runtimeConfig} 的结果（沿用全局思考强度）；
     * 兜底只留在 {@code RuntimeModel.text()} 一处，调用方不另算一份。</p>
     *
     * @param bypassModelId 旁路模型标识（关联 model_config.id）
     * @param settings      当前设置；{@code null} 则没有任何旁路覆盖
     */
    RuntimeModel bypassRuntimeModel(Long bypassModelId, SettingsView settings);
    /** 这一行的连接事实与能力声明，由调用方按自己的族取值。 */
    RuntimeModel resolveRuntimeConfig(Long id, SettingsView settings);
    Result<Void> add(ModelConfigCommand command);
    Result<Void> update(ModelConfigCommand command);
    Result<Void> del(Long id);
    Result<PageResult<ModelConfigVO>> list(Integer page, Integer pageSize);
    Result<ModelConfigVO> findById(Long id);

    /**
     * 提供商 + 模型的聚合视图：按 provider_config 分组，供模型配置页与输入框上拉框共用。
     * 未归属（含预设已删除的悬空引用）统一归入末尾的「未分组」。
     */
    Result<List<ProviderModelGroupVO>> catalog();

    /**
     * 清除指定模型的 API 凭据（凭据三态之「清除」，供 {@code DELETE /settings/model/credential}）。
     * 模型不存在时抛业务异常，不做静默成功。
     */
    Result<Void> clearCredential(Long id);
}
