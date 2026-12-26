import {computed, onMounted, ref} from 'vue';
import {AgentAPI, ModelAPI, ToolAPI} from '../../../services/api';
import {DEFAULT_AGENT_BUILTIN_KEY, type AgentPermissionMode, type AgentVO, type ModelConfigVO, type ReasoningEffort, type ToolVO} from '../../../types/chat';
import type {SelectOption} from '../../../types/ui';
import {isOk} from '../../../utils/api';
import {isImageModel} from '../../../utils/modelCapabilities';
import {reasoningEffortOptions} from '../../../composables/useReasoningEffort';
import {CUSTOM_REASONING_EFFORT, isCustomReasoningEffort, normalizeReasoningEffort, REASONING_EFFORT_MAX_LENGTH, validateReasoningEffort} from '../../../utils/enum';
import {useConfirm} from '../../../composables/useConfirm';
import {useSkillList} from '../../../composables/useSkillList';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
import {toast} from '../../../composables/useToast';
import {useI18n} from '../../../i18n';

/** 头像长度上限，与后端 `Agent.AVATAR_MAX_LENGTH` 一致 */
const AGENT_AVATAR_MAX_LENGTH = 255;
/** 预置技能数量上限，与后端 `Agent.REQUIRED_SKILL_MAX_SIZE` 一致 */
const AGENT_REQUIRED_SKILL_MAX = 3;

export function useAgentsTab() {
  const { t } = useI18n();
  const agentsList = ref<AgentVO[]>([]);
  const isAgentsLoading = ref(false);
  const agentsErrorMsg = ref('');
  const availableTools = ref<ToolVO[]>([]);
  const isToolsLoading = ref(false);
  const toolsErrorMsg = ref('');
  /** 预置技能清单：与设置页「技能」页签、输入区「+」菜单共用同一个 `/skill/list` */
  const {skills: availableSkills, isLoading: isSkillsLoading, loadError: skillsErrorMsg, load: loadSkills} = useSkillList();
  const modelsList = ref<ModelConfigVO[]>([]);

  const isEditingOrAddingAgent = ref(false);
  const editingAgentId = ref<number | string | null>(null);
  const agentForm = ref({
    name: '',
    modelId: '' as number | string,
    /** 跟随当前默认模型：勾上时只传开关，不绑具体模型；新建默认跟随 */
    followDefaultModel: true,
    description: '',
    avatar: '',
    prompt: '',
    toolList: [] as string[],
    /** 每次执行时预喂给模型的技能名（最多 3 项） */
    requireSkills: [] as string[],
    /** 是否可作为通用子代理被委派；只在非团队会话的委派目录里生效 */
    delegatable: false,
    /** 是否跟随默认权限档位：未自定义时子代理继承主会话档位、主会话继承默认智能体档位 */
    followDefaultPermission: true,
    /** 权限档位：该智能体执行时的审批与文件边界；跟随默认档位时不下发 */
    permissionMode: 'APPROVAL_REQUIRED' as AgentPermissionMode,
    /** 思考强度；空串表示沿用全局设置 */
    reasoningEffort: '' as ReasoningEffort | '',
    /** 单次执行的最大模型轮数；空串表示未声明，沿用框架默认 */
    maxSteps: '' as number | '',
  });
  /** 智能体表单的思考强度下拉模式：''（沿用全局）/ 预设值 / CUSTOM_REASONING_EFFORT。 */
  const effortMode = ref<string>('');
  const customEffortInput = ref('');
  const customEffortError = ref('');
  const isSubmittingAgent = ref(false);

  /** 列表区搜索词：只过滤展示，不影响已勾选项。 */
  const agentSearchQuery = ref('');

  /** 搜索命中「名称 + 描述」；Agent 没有标签字段，别硬造一个。 */
  const filteredAgents = computed(() => {
    const keyword = agentSearchQuery.value.trim().toLowerCase();
    if (!keyword) return agentsList.value;
    return agentsList.value.filter(agent =>
      (agent.name ?? '').toLowerCase().includes(keyword)
      || (agent.description ?? '').toLowerCase().includes(keyword)
    );
  });

  /** 批量操作模式：默认关闭，列表不显示左侧勾选框；点击「批量操作」后再显露。 */
  const isBatchMode = ref(false);
  /** 批量操作：勾选的智能体标识，按字符串比较（后端 id 可能是字符串） */
  const selectedAgentIds = ref<Array<number | string>>([]);
  const isApplyingBatchModel = ref(false);
  const isBatchDeleting = ref(false);

  /** 是否为外部 ACP 智能体：由「外部连接」设置统一管理，不在 Agent 页编辑或删除。 */
  const isExternalAgent = (agent: AgentVO): boolean => agent.kind === 'EXTERNAL';

  /** 可删判据与后端同源：内置、外部智能体与通用子代理都不可删，单条删除入口对它们不出现。 */
  const isAgentDeletable = (agent: AgentVO): boolean => !agent.builtinKey && !isExternalAgent(agent) && !agent.delegatable;

  /** 是否为内置默认智能体：它就是会话自己，不可禁用、删除或设为通用子代理。 */
  const isDefaultAgent = (agent: AgentVO): boolean => agent.builtinKey === DEFAULT_AGENT_BUILTIN_KEY;

  /** 当前编辑的是否是默认智能体（表单据此禁用「通用子代理」开关）。 */
  const editingIsDefaultAgent = computed(() => editingAgentId.value != null
    && agentsList.value.some(agent => isSameId(agent.id, editingAgentId.value as number | string) && isDefaultAgent(agent)));

  /** 同一性判定统一按字符串，避免 `5` 与 `"5"` 判不等。 */
  const isSameId = (left: number | string, right: number | string): boolean => String(left) === String(right);

  const isAgentSelected = (id: number | string): boolean =>
    selectedAgentIds.value.some(selected => isSameId(selected, id));

  const isAllAgentsSelected = computed(
    () => filteredAgents.value.length > 0 && filteredAgents.value.every(agent => isAgentSelected(agent.id))
  );

  const toggleAgentSelection = (id: number | string) => {
    if (isAgentSelected(id)) {
      selectedAgentIds.value = selectedAgentIds.value.filter(selected => !isSameId(selected, id));
    } else {
      selectedAgentIds.value = [...selectedAgentIds.value, id];
    }
  };

  /** 全选 / 取消全选：只作用于当前搜索结果，用户搜出来的意图就是「这一批」。 */
  const toggleAllAgents = () => {
    if (isAllAgentsSelected.value) {
      selectedAgentIds.value = selectedAgentIds.value.filter(
        selected => !filteredAgents.value.some(agent => isSameId(agent.id, selected))
      );
      return;
    }
    const visibleIds = filteredAgents.value.map(agent => agent.id);
    const merged = [...selectedAgentIds.value];
    for (const id of visibleIds) {
      if (!merged.some(selected => isSameId(selected, id))) merged.push(id);
    }
    selectedAgentIds.value = merged;
  };

  /** 退出批量操作：清空勾选，避免下次进来带着上次的状态。 */
  const clearBatchSelection = () => {
    selectedAgentIds.value = [];
  };

  const enterBatchMode = () => {
    isBatchMode.value = true;
  };

  const exitBatchMode = () => {
    isBatchMode.value = false;
    clearBatchSelection();
  };

  const loadAgents = async () => {
    isAgentsLoading.value = true;
    agentsErrorMsg.value = '';
    try {
      const res = await AgentAPI.list(1, 100);
      if (isOk(res.code)) {
        agentsList.value = res.data?.records ?? [];
        // 列表刷新后剔除已不存在的勾选项，否则「已选择 N 个」会越来越虚。
        selectedAgentIds.value = selectedAgentIds.value.filter(selected =>
          agentsList.value.some(agent => isSameId(agent.id, selected))
        );
      } else {
                agentsErrorMsg.value = t('settings.agents.errLoadList');
      }
    } catch {
      agentsErrorMsg.value = t('settings.agents.errLoad');
    } finally {
      isAgentsLoading.value = false;
    }
  };

  const loadTools = async () => {
    isToolsLoading.value = true;
    toolsErrorMsg.value = '';
    try {
      const res = await ToolAPI.list();
      if (isOk(res.code) && res.data) {
        availableTools.value = res.data;
            } else {
        toolsErrorMsg.value = t('settings.agents.errLoadTools');
      }
    } catch (e) {
      console.error('加载工具失败:', e);
      toolsErrorMsg.value = t('settings.agents.errLoadTools');
    } finally {
      isToolsLoading.value = false;
    }
  };

  const loadModels = async () => {
    try {
      // 聚合接口一次带出「提供商 → 模型」：同名模型来自不同提供商时，下拉里能分清来源。
      const res = await ModelAPI.catalog();
      if (isOk(res.code)) {
        modelsList.value = (res.data ?? []).flatMap(group => group.models ?? []).filter(model => !isImageModel(model));
      }
    } catch (e) {
      console.error('加载模型列表失败:', e);
    }
  };

  /** 基座模型下拉：按提供商分组，选中值仍是 model id。 */
  const modelOptions = computed<SelectOption<string | number>[]>(() => {
    const ungrouped = t('settings.models.ungrouped');
    return modelsList.value
      .filter(model => model.id !== undefined && model.id !== null)
      .map(model => ({
        label: model.modelName || t('settings.agents.modelFallback', { id: model.id ?? '' }),
        value: model.id as string | number,
        group: model.providerName || ungrouped,
        groupIcon: model.providerIcon ?? undefined,
      }));
  });

  /** DropUpSelect 的 v-model 只收 string | number，未选时为空串。 */
  const selectedModelValue = computed<string | number>({
    get: () => agentForm.value.modelId,
    set: (value) => {
      agentForm.value.modelId = value;
    },
  });

  const getModelName = (modelId?: number | string, followDefaultModel?: boolean) => {
    if (followDefaultModel === true) return t('settings.agents.followDefaultModelTag');
    if (!modelId) return t('settings.agents.modelUnboundTag');
    const found = modelsList.value.find(m => String(m.id) === String(modelId));
    return found?.modelName || t('settings.agents.modelFallback', { id: modelId });
  };

  /** 权限档位下拉：四档与安全中心同源（同一套文案，不另写一份）。 */
  const agentPermissionModeOptions = computed<SelectOption<string>[]>(() => [
    {value: 'READ_ONLY_REVIEW', label: t('settings.general.permissionReadOnlyReview')},
    {value: 'APPROVAL_REQUIRED', label: t('settings.general.permissionApprovalRequired')},
    {value: 'DELEGATED_APPROVAL', label: t('settings.general.permissionDelegatedApproval')},
    {value: 'FULL_ACCESS', label: t('settings.general.permissionFull')},
  ]);

  /** 切换通用子代理开关：默认智能体不可开启，点击直接无效。 */
  const toggleDelegatable = () => {
    if (editingIsDefaultAgent.value) return;
    agentForm.value.delegatable = !agentForm.value.delegatable;
  };

  /** 思考强度下拉：首项「沿用全局」，其后是预设档位，末尾为「自定义…」。 */
  const agentReasoningEffortOptions = computed<SelectOption<string>[]>(() => [
    {value: '', label: t('settings.agents.reasoningEffortFollowGlobal')},
    ...reasoningEffortOptions.map(option => ({value: option.value as string, label: option.label})),
    {value: CUSTOM_REASONING_EFFORT, label: t('reasoning.customOption')},
  ]);

  const setEffortMode = (value: string) => {
    effortMode.value = value;
    customEffortError.value = '';
    if (value !== CUSTOM_REASONING_EFFORT) {
      agentForm.value.reasoningEffort = value as ReasoningEffort | '';
      customEffortInput.value = '';
    }
  };

  const syncEffortFields = (raw: string | null | undefined) => {
    const value = raw ?? '';
    customEffortError.value = '';
    if (isCustomReasoningEffort(value)) {
      effortMode.value = CUSTOM_REASONING_EFFORT;
      customEffortInput.value = value.trim();
      agentForm.value.reasoningEffort = value.trim();
    } else {
      const normalized = value ? (normalizeReasoningEffort(value) ?? '') : '';
      effortMode.value = normalized;
      customEffortInput.value = '';
      agentForm.value.reasoningEffort = normalized;
    }
  };

  const startAddAgent = () => {
    exitBatchMode();
    editingAgentId.value = null;
    agentForm.value = {
      name: '',
      modelId: modelsList.value[0]?.id ?? '',
      followDefaultModel: true,
      description: '',
      avatar: '',
      prompt: '',
      toolList: [],
      requireSkills: [],
      delegatable: false,
      followDefaultPermission: true,
      permissionMode: 'APPROVAL_REQUIRED',
      reasoningEffort: '',
      maxSteps: '',
    };
    syncEffortFields('');
    isEditingOrAddingAgent.value = true;
  };

  const startEditAgent = (agent: AgentVO) => {
    exitBatchMode();
    editingAgentId.value = agent.id;
    agentForm.value = {
      name: agent.name || '',
      modelId: agent.modelId ?? '',
      // 跟随位以后端 AgentVO 为准：既然不跟随就没绑模型，那是待用户补的「未配置」态，不当跟随。
      followDefaultModel: agent.followDefaultModel === true,
      description: agent.description || '',
      avatar: agent.avatar || '',
      prompt: agent.prompt || '',
      toolList: agent.toolList ? [...agent.toolList] : [],
      requireSkills: agent.requireSkills ? [...agent.requireSkills] : [],
      delegatable: agent.delegatable === true,
      // 默认智能体的档位就是全局权限，不支持跟随默认档位：这一位对它恒为假。
      followDefaultPermission: agent.followDefaultPermission === true && !isDefaultAgent(agent),
      permissionMode: (agent.permissionMode as AgentPermissionMode) ?? 'APPROVAL_REQUIRED',
      reasoningEffort: agent.reasoningEffort ?? '',
      maxSteps: agent.maxSteps ?? '',
    };
    syncEffortFields(agent.reasoningEffort);
    isEditingOrAddingAgent.value = true;
  };

  const cancelAgentForm = () => {
    isEditingOrAddingAgent.value = false;
    editingAgentId.value = null;
  };

  const selectAllAgentTools = () => {
    agentForm.value.toolList = availableTools.value.map(t => t.name);
  };

  const clearAgentTools = () => {
    agentForm.value.toolList = [];
  };

  /** 预置技能数量上限，与后端 `Agent.REQUIRED_SKILL_MAX_SIZE` 一致 */
  const missingRequireSkills = computed(() => {
    const available = new Set(availableSkills.value.map(skill => skill.name));
    return agentForm.value.requireSkills.filter(name => !available.has(name));
  });

  /** 预置技能勾选：达到上限后其余项置灰，不再可选。 */
  const toggleRequireSkill = (name: string) => {
    const selected = agentForm.value.requireSkills;
    if (selected.includes(name)) {
      agentForm.value.requireSkills = selected.filter(item => item !== name);
      return;
    }
    if (selected.length >= AGENT_REQUIRED_SKILL_MAX) return;
    agentForm.value.requireSkills = [...selected, name];
  };

  const removeRequireSkill = (name: string) => {
    agentForm.value.requireSkills = agentForm.value.requireSkills.filter(item => item !== name);
  };

  const clearRequireSkills = () => {
    agentForm.value.requireSkills = [];
  };

  const isRequireSkillLocked = (name: string): boolean => {
    const selected = agentForm.value.requireSkills;
    return !selected.includes(name) && selected.length >= AGENT_REQUIRED_SKILL_MAX;
  };

  const handleSaveAgent = async () => {
    if (!agentForm.value.name.trim()) {
      toast(t('settings.agents.errNameRequired'), 'danger');
      return;
    }
    if (!agentForm.value.followDefaultModel && !agentForm.value.modelId) {
      toast(t('settings.agents.errModelRequired'), 'danger');
      return;
    }
    if (!agentForm.value.prompt.trim()) {
      toast(t('settings.agents.errPromptRequired'), 'danger');
      return;
    }
    // 轮数三态：空串 = 不修改（沿用后端原值），正整数 = 生效；非正数在前端就拒。
    const maxSteps = agentForm.value.maxSteps === '' ? undefined : agentForm.value.maxSteps;
    if (maxSteps !== undefined && (!Number.isInteger(maxSteps) || maxSteps <= 0)) {
      toast(t('settings.agents.maxStepsInvalid'), 'danger');
      return;
    }
    // 与后端 Agent.AVATAR_MAX_LENGTH 一致（init.sql 列宽同为 255）
    if (agentForm.value.avatar.trim().length > AGENT_AVATAR_MAX_LENGTH) {
      toast(t('settings.agents.errAvatarTooLong', { max: AGENT_AVATAR_MAX_LENGTH }), 'danger');
      return;
    }

    let resolvedEffort = agentForm.value.reasoningEffort;
    if (effortMode.value === CUSTOM_REASONING_EFFORT) {
      const reason = validateReasoningEffort(customEffortInput.value);
      if (reason !== null) {
        customEffortError.value = reason === 'tooLong'
          ? t('reasoning.invalidTooLong')
          : reason === 'whitespace'
            ? t('reasoning.invalidWhitespace')
            : t('reasoning.invalidEmpty');
        return;
      }
      customEffortError.value = '';
      resolvedEffort = normalizeReasoningEffort(customEffortInput.value) ?? '';
      agentForm.value.reasoningEffort = resolvedEffort;
    }

    isSubmittingAgent.value = true;
    try {
      // 模型来源走显式开关：跟随默认模型时只传开关，不传 modelId（后端据此清掉已绑定模型）。
      const followDefaultModel = agentForm.value.followDefaultModel;
      const modelId = followDefaultModel ? undefined : agentForm.value.modelId;
      const reasoningEffort = resolvedEffort;
      // 权限来源同样是显式开关：跟随默认档位时只传开关，不传 permissionMode。
      const followDefaultPermission = agentForm.value.followDefaultPermission;
      const permissionMode = followDefaultPermission ? undefined : agentForm.value.permissionMode;
      if (editingAgentId.value) {
        const res = await AgentAPI.update({
          id: editingAgentId.value,
          name: agentForm.value.name.trim(),
          modelId,
          followDefaultModel,
          description: agentForm.value.description.trim() || undefined,
          // 更新时始终传字符串：空串 = 清除头像；不传 = 不修改
          avatar: agentForm.value.avatar.trim(),
          prompt: agentForm.value.prompt.trim(),
          toolList: [...agentForm.value.toolList],
          requireSkills: [...agentForm.value.requireSkills],
          delegatable: agentForm.value.delegatable,
          followDefaultPermission,
          permissionMode,
          reasoningEffort,
          maxSteps,
        });
                if (isOk(res.code)) {
          toast(t('settings.agents.toastUpdated'), 'success');
          isEditingOrAddingAgent.value = false;
          await loadAgents();
        } else {
          // 业务失败是 HTTP 200 + code 非成功：后端 errMsg 是唯一线索，必须上屏
          toast(res.errMsg || t('settings.agents.errUpdate'), 'danger');
        }
      } else {
        const res = await AgentAPI.add({
          name: agentForm.value.name.trim(),
          modelId,
          followDefaultModel,
          description: agentForm.value.description.trim() || undefined,
          avatar: agentForm.value.avatar.trim() || undefined,
          prompt: agentForm.value.prompt.trim(),
          toolList: agentForm.value.toolList.length > 0 ? [...agentForm.value.toolList] : undefined,
          requireSkills: agentForm.value.requireSkills.length > 0 ? [...agentForm.value.requireSkills] : undefined,
          delegatable: agentForm.value.delegatable,
          followDefaultPermission,
          permissionMode,
          reasoningEffort,
          maxSteps,
        });
                if (isOk(res.code)) {
          toast(t('settings.agents.toastCreated'), 'success');
          isEditingOrAddingAgent.value = false;
          await loadAgents();
        } else {
          toast(res.errMsg || t('settings.agents.errCreate'), 'danger');
        }
      }
    } catch {
      toast(t('settings.agents.errSave'), 'danger');
    } finally {
      isSubmittingAgent.value = false;
    }
  };

  const { confirm } = useConfirm();

  const handleDeleteAgent = async (agent: AgentVO) => {
        const confirmed = await confirm({
      title: t('settings.agents.confirmDeleteTitle'),
      message: t('settings.agents.confirmDeleteContent', { name: agent.name }),
      confirmText: t('common.confirmDelete'),
      cancelText: t('common.cancel'),
      type: 'danger',
    });
    if (!confirmed) return;

    try {
      const res = await AgentAPI.delById(agent.id);
      if (isOk(res.code)) {
        toast(t('settings.agents.toastDeleted'), 'success');
        await loadAgents();
      } else {
        toast(res.errMsg || t('settings.agents.errDelete'), 'danger');
      }
    } catch {
      toast(t('settings.agents.errDeleteException'), 'danger');
    }
  };

  /** 把勾选的智能体统一绑定到二级菜单里选中的模型。 */
  const handleApplyBatchModel = async (modelId: number | string) => {
    isApplyingBatchModel.value = true;
    try {
      const res = await AgentAPI.changeModelBatch({
        ids: [...selectedAgentIds.value],
        modelId,
      });
      if (isOk(res.code)) {
        toast(
          t('settings.agents.toastBatchModelApplied', { count: res.data ?? selectedAgentIds.value.length }),
          'success'
        );
        exitBatchMode();
        await loadAgents();
      } else {
        // 业务错误是 HTTP 200 + code 非成功：必须把后端文案上屏，否则用户只知道「失败了」。
        toast(res.errMsg || t('settings.agents.errBatchModel'), 'danger');
      }
    } catch {
      toast(t('settings.agents.errBatchModelException'), 'danger');
    } finally {
      isApplyingBatchModel.value = false;
    }
  };

  /** 批量删除：任一勾选项不可删时后端整批拒掉，errMsg 原样上屏。 */
  const handleBatchDelete = async () => {
    const confirmed = await confirm({
      title: t('settings.agents.confirmBatchDeleteTitle'),
      message: t('settings.agents.confirmBatchDeleteContent', { count: selectedAgentIds.value.length }),
      confirmText: t('common.confirmDelete'),
      cancelText: t('common.cancel'),
      type: 'danger',
    });
    if (!confirmed) return;

    isBatchDeleting.value = true;
    try {
      const res = await AgentAPI.batchDelete({ ids: [...selectedAgentIds.value] });
      if (isOk(res.code)) {
        toast(
          t('settings.agents.toastBatchDeleted', { count: res.data ?? selectedAgentIds.value.length }),
          'success'
        );
        exitBatchMode();
        await loadAgents();
      } else {
        toast(res.errMsg || t('settings.agents.errBatchDelete'), 'danger');
      }
    } catch {
      toast(t('settings.agents.errBatchDeleteException'), 'danger');
    } finally {
      isBatchDeleting.value = false;
    }
  };

  /**
   * 批量操作二级菜单：一级是「设置基座模型」与「批量删除」。
   *
   * <p>模型清单收在「设置基座模型」的子菜单里，选哪一项就直接对已勾选项生效，
   * 不必先在本条工具栏选好模型再点一次「应用」。</p>
   */
  const batchMenuItems = computed<ActionMenuItem[]>(() => {
    const busy = isApplyingBatchModel.value || isBatchDeleting.value;
    const noSelection = selectedAgentIds.value.length === 0;
    const modelChildren: ActionMenuItem[] = modelOptions.value.map(option => ({
      key: `batch-model-${option.value}`,
      label: option.label,
      hint: option.group,
      disabled: busy,
      onSelect: () => handleApplyBatchModel(option.value),
    }));
    return [
      {
        key: 'batch-model',
        label: t('settings.agents.batchSetModel'),
        hint: t('settings.agents.batchSetModelHint'),
        disabled: noSelection || busy || modelChildren.length === 0,
        children: modelChildren,
      },
      {
        key: 'batch-delete',
        label: t('settings.agents.batchDelete'),
        hint: t('settings.agents.batchDeleteHint'),
        separatorBefore: true,
        disabled: noSelection || busy,
        onSelect: () => handleBatchDelete(),
      },
    ];
  });

  onMounted(async () => {
    await Promise.all([loadAgents(), loadTools(), loadModels(), loadSkills()]);
  });

  return {
    agentsList,
    isAgentsLoading,
    agentsErrorMsg,
    availableTools,
    isToolsLoading,
    toolsErrorMsg,
    availableSkills,
    isSkillsLoading,
    skillsErrorMsg,
    requireSkillsMax: AGENT_REQUIRED_SKILL_MAX,
    modelsList,
    modelOptions,
    agentReasoningEffortOptions,
    effortMode,
    customEffortInput,
    customEffortError,
    setEffortMode,
    reasoningEffortMaxLength: REASONING_EFFORT_MAX_LENGTH,
    customReasoningEffortSentinel: CUSTOM_REASONING_EFFORT,
    agentPermissionModeOptions,
    selectedModelValue,
    isEditingOrAddingAgent,
    editingAgentId,
    agentForm,
    isSubmittingAgent,
    agentSearchQuery,
    filteredAgents,
    isBatchMode,
    selectedAgentIds,
    isApplyingBatchModel,
    isBatchDeleting,
    isAllAgentsSelected,
    isAgentSelected,
    isAgentDeletable,
    isDefaultAgent,
    isExternalAgent,
    editingIsDefaultAgent,
    toggleDelegatable,
    toggleAgentSelection,
    toggleAllAgents,
    enterBatchMode,
    exitBatchMode,
    clearBatchSelection,
    handleApplyBatchModel,
    handleBatchDelete,
    batchMenuItems,
    loadAgents,
    loadTools,
    getModelName,
    startAddAgent,
    startEditAgent,
    cancelAgentForm,
    selectAllAgentTools,
    clearAgentTools,
    toggleRequireSkill,
    removeRequireSkill,
    clearRequireSkills,
    missingRequireSkills,
    isRequireSkillLocked,
    handleSaveAgent,
    handleDeleteAgent,
  };
}
