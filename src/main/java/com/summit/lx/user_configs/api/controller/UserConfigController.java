package com.summit.lx.user_configs.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.user_configs.api.request.UserConfigRequest;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.UserConfigService;
import com.summit.lx.user_configs.application.vo.UserConfigVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * UserConfig 接口层。
 *
 * <p><b>本地单实例（HC-1）</b>：设置是进程级单例，读写入口不带用户参数，
 * 服务端按单例行定位。端点路径保持 {@code /config/current} 与 {@code /config/current/update}。</p>
 */
@RestController
@RequestMapping({"/config"})
@RequiredArgsConstructor
public class UserConfigController {
    private final UserConfigService service;

    /** 当前实例的通用配置（工作空间类型等）；无配置行时返回默认视图。 */
    @GetMapping("/current")
    public Result<UserConfigVO> current() {
        return service.current();
    }

    /** 更新当前实例的通用配置（无需传 id，服务端按单例行定位）。 */
    @PostMapping("/current/update")
    public Result<Void> updateCurrent(@RequestBody UserConfigRequest request) {
        return service.update(toCommand(request));
    }

    private UserConfigCommand toCommand(UserConfigRequest request) {
        return UserConfigCommand.builder()
                .id(request.getId())
                .planMaxReminders(request.getPlanMaxReminders())
                .modelId(request.getModelId())
                .workspaceType(request.getType())
                .maxTokens(request.getMaxTokens())
                .reasoningEffort(request.getReasoningEffort())
                .renderTheme(request.getRenderTheme())
                .dataDir(request.getDataDir())
                .skillDir(request.getSkillDir())
                .loadGlobalSkills(request.getLoadGlobalSkills())
                .teamSize(request.getTeamSize())
                .bypassModelId(request.getBypassModelId())
                .bypassModelIdPresent(request.isBypassModelIdPresent())
                .bypassReasoningEffort(request.getBypassReasoningEffort())
                .bypassReasoningEffortPresent(request.isBypassReasoningEffortPresent())
                .bypassCompaction(request.getBypassCompaction())
                .bypassPrediction(request.getBypassPrediction())
                .bypassSessionNaming(request.getBypassSessionNaming())
                .fontScale(request.getFontScale())
                .fontScalePresent(request.isFontScalePresent())
                .imageModelId(request.getImageModelId())
                .imageModelIdPresent(request.isImageModelIdPresent())
                .speechModelId(request.getSpeechModelId())
                .speechModelIdPresent(request.isSpeechModelIdPresent())
                .speechMode(request.getSpeechMode())
                .speechModePresent(request.isSpeechModePresent())
                .localSpeechModelId(request.getLocalSpeechModelId())
                .localSpeechModelIdPresent(request.isLocalSpeechModelIdPresent())
                .transcriptionModelId(request.getTranscriptionModelId())
                .transcriptionModelIdPresent(request.isTranscriptionModelIdPresent())
                .transcriptionMode(request.getTranscriptionMode())
                .transcriptionModePresent(request.isTranscriptionModePresent())
                .localTranscriptionModelId(request.getLocalTranscriptionModelId())
                .localTranscriptionModelIdPresent(request.isLocalTranscriptionModelIdPresent())
                .transcriptionLanguage(request.getTranscriptionLanguage())
                .transcriptionLanguagePresent(request.isTranscriptionLanguagePresent())
                .imageGenerationMaxCalls(request.getImageGenerationMaxCalls())
                .streamChat(request.getStreamChat())
                .streamChatPresent(request.isStreamChatPresent())
                .pluginPrefsJson(request.getPluginPrefsJson())
                .pluginPrefsJsonPresent(request.isPluginPrefsJsonPresent())
                .gitWorktreePath(request.getGitWorktreePath())
                .gitWorktreePathPresent(request.isGitWorktreePathPresent())
                .modelMaxRetries(request.getModelMaxRetries())
                .modelMaxRetryDelayMs(request.getModelMaxRetryDelayMs())
                .subAgentMode(request.getSubAgentMode())
                .browserUaSanitization(request.getBrowserUaSanitization())
                .keepAwake(request.getKeepAwake())
                .hideOnClose(request.getHideOnClose())
                .browserSettings(request.getBrowserSettings())
                .collectUrls(request.getCollectUrls())
                .autoMemoryDistill(request.getAutoMemoryDistill())
                .wikiMaxEntries(request.getWikiMaxEntries())
                .wikiMaxTokens(request.getWikiMaxTokens())
                .contextWindow(request.getContextWindow())
                .profileStats(request.getProfileStats())
                .build();
    }
}
