package com.summit.dp.model.application.command;

import com.summit.dp.model.domain.model.ModelCapability;

import java.util.List;

/**
 * 批量添加模型：同一提供商下按「模型名 + 用途」判重。
 *
 * @param capability 这一批模型的接口用途；空表示文本模型
 */
public record BatchModelCommand(Long providerConfigId, List<String> modelNames, Boolean vision,
                                ModelCapability capability) {
}
