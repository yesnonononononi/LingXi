import {t} from '../i18n';
import type {SelectOption} from '../types/ui';

/**
 * 参与 provider 分组的模型最小投影。
 *
 * <p>聊天输入区、定时任务表单、模型目录聚合组传进来的模型对象并不相同，
 * 但分组只需要这几个字段，所以这里不绑定具体 VO。</p>
 */
export interface ProviderGroupedModel {
  readonly id?: string | number;
  readonly name?: string | null;
  readonly modelName?: string | null;
  readonly providerName?: string | null;
  readonly providerIcon?: string | null;
}

/** 选项值投影：各调用点主键类型不同（number / string），由调用方显式决定。 */
export type ModelValueProjection<T extends string | number> = (model: ProviderGroupedModel) => T;

/**
 * 模型下拉的 provider 分组口径（唯一入口）。
 *
 * <p>组名取提供商展示名，未归属的并进「未分组」；图标只挂组上，选项名里**不再**拼
 * `provider/model` 前缀 —— 前缀把组标题的信息重复进每个选项，窄面板里首先被截断。</p>
 *
 * <p>任何模型下拉都必须经过这里：同一份模型目录在一个入口分组、在另一个入口平铺，
 * 就是「设置页旁路模型下拉漏了分组」那类问题的来源。</p>
 */
export function providerGroupedOptions<T extends string | number>(
  models: readonly ProviderGroupedModel[],
  toValue: ModelValueProjection<T>,
): SelectOption<T>[] {
  const ungrouped = t('chat.input.ungroupedProvider');
  return models.map(model => ({
    value: toValue(model),
    label: modelLabel(model),
    group: (model.providerName ?? '').trim() || ungrouped,
    groupIcon: model.providerIcon ?? undefined,
  }));
}

/** 选项展示名：优先自动命名，其次模型名，最后用 id 占位。 */
function modelLabel(model: ProviderGroupedModel): string {
  const named = (model.name ?? '').trim();
  if (named) return named;
  const modelName = (model.modelName ?? '').trim();
  return modelName || t('session.modelFallback', {id: model.id ?? ''});
}
