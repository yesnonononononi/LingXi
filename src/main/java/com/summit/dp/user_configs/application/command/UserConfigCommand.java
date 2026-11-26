package com.summit.dp.user_configs.application.command;

/** UserConfig 应用层命令（生成骨架） */

public record UserConfigCommand(
        Long id,
        String permissionMode,
        Integer planMaxReminders,
        Long modelId,
        Long agentId,
        boolean agentIdPresent,
        String workspaceType,
        Integer maxTokens,
        String reasoningEffort,
        String renderTheme,
        String dataDir,
        String skillDir,
        Integer teamSize,
        Long compactModelId,
        boolean compactModelIdPresent,
        Long predicateModelId,
        boolean predicateModelIdPresent,
        String fontScale,
        boolean fontScalePresent,
        Long imageModelId,
        boolean imageModelIdPresent,
        Integer imageGenerationMaxCalls,
        Boolean streamChat,
        boolean streamChatPresent,
        String pluginPrefsJson,
        boolean pluginPrefsJsonPresent,
        Integer modelMaxRetries,
        Integer modelMaxRetryDelayMs,
        Boolean subAgentMode,
        Boolean autoMemoryDistill
)  {
    public UserConfigCommand(Long id, String permissionMode, Integer planMaxReminders,
                             Long modelId, Long agentId, boolean agentIdPresent, String workspaceType,
                             Integer maxTokens, String reasoningEffort, String renderTheme, String dataDir,
                             String skillDir, Integer teamSize, Long compactModelId, boolean compactModelIdPresent,
                             Long predicateModelId, boolean predicateModelIdPresent, String fontScale, boolean fontScalePresent,
                             Long imageModelId, boolean imageModelIdPresent, Integer imageGenerationMaxCalls,
                             Boolean streamChat, boolean streamChatPresent) {
        this(id, permissionMode, planMaxReminders, modelId, agentId, agentIdPresent,
                workspaceType, maxTokens, reasoningEffort, renderTheme, dataDir, skillDir, teamSize,
                compactModelId, compactModelIdPresent, predicateModelId, predicateModelIdPresent, fontScale, fontScalePresent,
                imageModelId, imageModelIdPresent, imageGenerationMaxCalls, streamChat, streamChatPresent, null, false, null, null,
                null, null);
    }

    public UserConfigCommand(Long id, String permissionMode, Integer planMaxReminders,
                             Long modelId, Long agentId, boolean agentIdPresent, String workspaceType,
                             Integer maxTokens, String reasoningEffort, String renderTheme, String dataDir,
                             String skillDir, Integer teamSize, Long compactModelId, boolean compactModelIdPresent,
                             String fontScale, boolean fontScalePresent) {
        this(id, permissionMode, planMaxReminders, modelId, agentId, agentIdPresent,
                workspaceType, maxTokens, reasoningEffort, renderTheme, dataDir, skillDir, teamSize,
                compactModelId, compactModelIdPresent, null, false, fontScale, fontScalePresent, null, false,
                null, null, false, null, false, null, null, null, null);
    }

    public UserConfigCommand(Long id, String permissionMode, Integer planMaxReminders,
                             Long modelId, Long agentId, boolean agentIdPresent, String workspaceType,
                             Integer maxTokens, String reasoningEffort, String renderTheme, String dataDir,
                             String skillDir, Integer teamSize, Long compactModelId, boolean compactModelIdPresent,
                             String fontScale, boolean fontScalePresent, Long imageModelId,
                             boolean imageModelIdPresent, Integer imageGenerationMaxCalls) {
        this(id, permissionMode, planMaxReminders, modelId, agentId, agentIdPresent,
                workspaceType, maxTokens, reasoningEffort, renderTheme, dataDir, skillDir, teamSize,
                compactModelId, compactModelIdPresent, null, false, fontScale, fontScalePresent, imageModelId,
                imageModelIdPresent, imageGenerationMaxCalls, null, false, null, false, null, null, null, null);
    }
}
