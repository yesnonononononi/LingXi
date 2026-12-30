package com.summit.lx.agent.application.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.command.AgentBatchDeleteCommand;
import com.summit.lx.agent.application.command.AgentBatchModelCommand;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.port.TeamMembershipQuery;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@code AgentServiceImpl} 的入口校验与字段应用：校验不过一律回业务错误且不得落库，
 * 通过后只应用本次传入（非 null）的字段。
 */
class AgentServiceTest {

    private final AgentRepository repository = mock(AgentRepository.class);
    private final ModelService modelService = mock(ModelService.class);
    private final ToolCatalog toolCatalog = mock(ToolCatalog.class);
    private final SkillQueryService skillQueryService = mock(SkillQueryService.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final TeamMembershipQuery teamMembershipQuery = mock(TeamMembershipQuery.class);
    private final AgentServiceImpl service =
            new AgentServiceImpl(repository, new AgentValidator(modelService, toolCatalog, skillQueryService),
                    sessionRepository, teamMembershipQuery);

    private AgentCommand validCreate() {
        AgentCommand command = new AgentCommand();
        command.setName("客服助手");
        command.setModelId(9L);
        command.setPrompt("你是助手");
        command.setFollowDefaultPermission(true);
        return command;
    }

    private void stubValidDependencies() {
        when(modelService.findById(any())).thenReturn(Result.success(
                ModelConfigVO.builder().capability(ModelCapability.CHAT).build()));
        when(toolCatalog.names()).thenReturn(Set.of("read_file"));
    }

    @Test
    @DisplayName("按 id 查询：id 为空拒成业务错误")
    void findByIdRejectsNull() {
        assertThrows(ClientException.class, () -> service.findById(null));
    }

    @Test
    @DisplayName("按 id 查询：不存在拒成业务错误，不得漏成 500")
    void findByIdRejectsMissing() {
        when(repository.findById(7L)).thenReturn(Optional.empty());
        assertThrows(ClientException.class, () -> service.findById(7L));
    }

    @Test
    @DisplayName("新增：校验不过不落库")
    void addRejectsInvalidWithoutSaving() {
        AgentCommand command = validCreate();
        command.setName("   ");
        assertThrows(ClientException.class, () -> service.add(command));
        verify(repository, never()).saveReturningId(any());
    }

    @Test
    @DisplayName("新增：校验通过则以「启用」态落库，并回传新建记录的标识")
    void addPersistsEnabledAgent() {
        stubValidDependencies();
        when(repository.saveReturningId(any())).thenReturn(99L);
        Result<AgentVO> result = service.add(validCreate());

        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        verify(repository).saveReturningId(saved.capture());
        assertEquals("客服助手", saved.getValue().getName());
        assertEquals(Agent.STATUS_ENABLED, saved.getValue().getStatus());
        assertEquals(99L, result.getData().getId(), "新建接口回传标识，前端据此定位刚建的那一条");
    }

    @Test
    @DisplayName("更新：校验不过不落库")
    void updateRejectsInvalidWithoutSaving() {
        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setPrompt("   ");
        assertThrows(ClientException.class, () -> service.update(command));
        verify(repository, never()).updateById(any());
    }

    @Test
    @DisplayName("更新：只改本次传入字段，未传入字段保持原值")
    void updateAppliesOnlyProvidedFields() {
        stubValidDependencies();
        Agent existing = Agent.builder().id(1L).name("旧名").modelId(9L).prompt("旧词").build();
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setName("新名");

        service.update(command);

        ArgumentCaptor<Agent> updated = ArgumentCaptor.forClass(Agent.class);
        verify(repository).updateById(updated.capture());
        assertEquals("新名", updated.getValue().getName());
        assertEquals("旧词", updated.getValue().getPrompt(), "未传入的字段不能被清掉");
    }

    @Test
    @DisplayName("删除：id 为空拒成业务错误")
    void delByIdRejectsNull() {
        assertThrows(ClientException.class, () -> service.delById(null));
    }

    @Test
    @DisplayName("批量改模型：返回被改的条数")
    void changeModelBatchAppliesSameModelToAll() {
        stubValidDependencies();
        List<Agent> changed = List.of(
                Agent.builder().id(1L).name("甲").modelId(42L).prompt("p").build(),
                Agent.builder().id(2L).name("乙").modelId(42L).prompt("p").build());
        when(repository.changeModel(List.of(1L, 2L), 42L)).thenReturn(changed);

        Result<Integer> result = service.changeModelBatch(batchCommand(List.of(1L, 2L), 42L));

        assertEquals(1, result.getCode(), "成功码必须是 1，否则前端 isOk 判失败");
        assertEquals(2, result.getData(), "条数必须落在 data 上，不能被 success(Integer) 重载吞成业务码");
    }

    @Test
    @DisplayName("批量改模型：未勾选任何智能体直接拒成业务错误")
    void changeModelBatchRejectsEmptySelection() {
        stubValidDependencies();

        assertThrows(ClientException.class, () -> service.changeModelBatch(batchCommand(List.of(), 42L)));
        verify(repository, never()).changeModel(any(), any());
    }

    @Test
    @DisplayName("批量改模型：未指定模型直接拒成业务错误")
    void changeModelBatchRejectsMissingModel() {
        stubValidDependencies();

        assertThrows(ClientException.class, () -> service.changeModelBatch(batchCommand(List.of(1L), null)));
        verify(repository, never()).changeModel(any(), any());
    }

    @Test
    @DisplayName("新增：跟随默认档位不落具体档位，显式档位按传入落库，两者都没给直接拒")
    void addCarriesPermissionMode() {
        stubValidDependencies();
        service.add(validCreate());
        AgentCommand full = validCreate();
        full.setFollowDefaultPermission(false);
        full.setPermissionMode("full_access");
        service.add(full);
        AgentCommand missing = validCreate();
        missing.setFollowDefaultPermission(false);
        assertThrows(ClientException.class, () -> service.add(missing), "既未跟随默认也不给档位：拒成业务错误");

        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        verify(repository, times(2)).saveReturningId(saved.capture());
        assertTrue(saved.getAllValues().get(0).isFollowDefaultPermission(), "跟随默认档位");
        assertNull(saved.getAllValues().get(0).getPermissionMode(), "跟随默认档位时不落具体档位");
        assertEquals(AgentPermissionMode.FULL_ACCESS, saved.getAllValues().get(1).getPermissionMode());
        assertFalse(saved.getAllValues().get(1).isFollowDefaultPermission());
    }

    @Test
    @DisplayName("更新：只传权限档位也能落库；空串与未知档位拒绍写入，已存值不变")
    void updateAppliesPermissionModeOnly() {
        stubValidDependencies();
        Agent existing = Agent.builder().id(1L).name("旧名").modelId(9L).prompt("旧词").build();
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setPermissionMode("delegated_approval");
        service.update(command);
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, existing.getPermissionMode());
        assertFalse(existing.isFollowDefaultPermission());

        command.setPermissionMode("");
        ClientException blank = assertThrows(ClientException.class, () -> service.update(command));
        assertTrue(blank.getMessage().contains("权限档位"), blank.getMessage());
        command.setPermissionMode("TURBO");
        assertThrows(ClientException.class, () -> service.update(command));
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, existing.getPermissionMode(), "被拒的写入不得改动已存值");

        command.setFollowDefaultPermission(true);
        service.update(command);
        assertTrue(existing.isFollowDefaultPermission(), "跟随默认档位");
        assertNull(existing.getPermissionMode(), "跟随默认档位时清掉已绑定档位");

        command.setFollowDefaultPermission(false);
        command.setPermissionMode(AgentPermissionMode.READ_ONLY_REVIEW.name());
        service.update(command);
        assertEquals(AgentPermissionMode.READ_ONLY_REVIEW, existing.getPermissionMode(), "只读访问也是可选档位");
        assertFalse(existing.isFollowDefaultPermission());
    }

    @Test
    @DisplayName("查询：下发自定义档位名；跟随默认档位的记录档位为空、跟随位为真")
    void findByIdExposesPermissionMode() {
        when(repository.findById(5L)).thenReturn(Optional.of(Agent.builder().id(5L).name("甲").prompt("p")
                .permissionMode(AgentPermissionMode.DELEGATED_APPROVAL).build()));

        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL.name(), service.findById(5L).getData().getPermissionMode());
        assertFalse(service.findById(5L).getData().getFollowDefaultPermission());

        when(repository.findById(6L)).thenReturn(Optional.of(Agent.builder().id(6L).name("乙").prompt("p")
                .followDefaultPermission(true).build()));
        assertNull(service.findById(6L).getData().getPermissionMode(), "跟随默认档位时不下发具体档位");
        assertTrue(service.findById(6L).getData().getFollowDefaultPermission());
    }

    @Test
    @DisplayName("删除：内置智能体拒绍删除，只能禁用或改配")
    void delByIdRejectsBuiltinAgent() {
        when(repository.findById(1L)).thenReturn(Optional.of(Agent.builder().id(1L).name("浏览器操控")
                .kind(AgentKind.SYSTEM).builtinKey("browser-control").prompt("p").build()));

        assertThrows(ClientException.class, () -> service.delById(1L));
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("删除：默认智能体被点名拒绍，理由是它本身就是会话的执行体")
    void delByIdRejectsDefaultAgent() {
        when(repository.findById(1L)).thenReturn(Optional.of(Agent.builder().id(1L).name("默认智能体")
                .kind(AgentKind.SYSTEM).builtinKey(Agent.BUILTIN_KEY_DEFAULT).prompt("p").build()));

        ClientException error = assertThrows(ClientException.class, () -> service.delById(1L));
        assertTrue(error.getMessage().contains("默认智能体"), error.getMessage());
        assertTrue(error.getMessage().contains("不支持删除"), error.getMessage());
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("默认智能体：未指定执行体读的就是内置 default 记录；记录缺失直接报错，不回落")
    void defaultAgentReadsTheBuiltinRecord() {
        doCallRealMethod().when(repository).requireDefault();
        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)).thenReturn(Optional.of(
                Agent.builder().id(31L).name("默认智能体").kind(AgentKind.SYSTEM)
                        .builtinKey(Agent.BUILTIN_KEY_DEFAULT).prompt("").build()));

        AgentVO defaultAgent = service.defaultAgent();
        assertEquals(31L, defaultAgent.getId(), "未指定执行体即默认智能体");
        assertTrue(defaultAgent.isBuiltinDefault(), "默认智能体视图必须保留 SYSTEM + default 身份，供按需披露判据使用");

        when(repository.findByBuiltinKey(Agent.BUILTIN_KEY_DEFAULT)).thenReturn(Optional.empty());
        ClientException error = assertThrows(ClientException.class, () -> service.defaultAgent());
        assertTrue(error.getMessage().contains("默认智能体"), error.getMessage());
    }

    @Test
    @DisplayName("删除：通用子代理与单条删除同一判据，先取消标记再删")
    void delByIdRejectsDelegatableAgent() {
        when(repository.findById(1L)).thenReturn(Optional.of(Agent.builder().id(1L).name("架构师")
                .delegatable(true).prompt("p").build()));

        ClientException error = assertThrows(ClientException.class, () -> service.delById(1L));
        assertTrue(error.getMessage().contains("通用子代理"), "拒绝理由要能让用户知道该先改哪一位：" + error.getMessage());
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("删除：仍被会话用作执行体的智能体不可删")
    void delByIdRejectsSessionBoundAgent() {
        when(repository.findById(1L)).thenReturn(Optional.of(plainAgent(1L, "客服")));
        when(sessionRepository.countByExecutorAgents(anyCollection())).thenReturn(Map.of(1L, 3L));

        ClientException error = assertThrows(ClientException.class, () -> service.delById(1L));
        assertTrue(error.getMessage().contains("3 个会话"), "要求带上引用条数，否则用户不知道从哪查：" + error.getMessage());
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("删除：仍是团队成员的智能体不可删，拒绝文案点名团队")
    void delByIdRejectsTeamMember() {
        when(repository.findById(1L)).thenReturn(Optional.of(plainAgent(1L, "客服")));
        when(teamMembershipQuery.teamNamesByAgentIds(anyCollection()))
                .thenReturn(Map.of(1L, List.of("软件开发团队")));

        ClientException error = assertThrows(ClientException.class, () -> service.delById(1L));
        assertTrue(error.getMessage().contains("软件开发团队"),
                "要求点名是哪个团队挡住的，否则用户不知道从哪查：" + error.getMessage());
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("删除：可删的智能体正常落删")
    void delByIdDeletesPlainAgent() {
        Agent agent = plainAgent(1L, "客服");
        when(repository.findById(1L)).thenReturn(Optional.of(agent));

        service.delById(1L);

        verify(repository).delete(agent);
    }

    @Test
    @DisplayName("批量删除：勾选项全部可删时一次删掉整批并返回条数")
    void batchDelDeletesAllWhenDeletable() {
        when(repository.findList(any())).thenReturn(List.of(plainAgent(1L, "甲"), plainAgent(2L, "乙")));

        Result<Integer> result = service.batchDel(batchDelete(List.of(1L, 2L)));

        assertEquals(1, result.getCode(), "成功码必须是 1，否则前端 isOk 判失败");
        assertEquals(2, result.getData(), "条数必须落在 data 上，不能被 success(Integer) 重载吞成业务码");
        verify(repository).deleteByIds(List.of(1L, 2L));
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("批量删除：勾选里混入内置或通用子代理就整批拒掉，一条都不删")
    void batchDelRejectsWholeBatchOnUndeletableItem() {
        Agent plain = plainAgent(1L, "甲");
        Agent builtin = Agent.builder().id(2L).name("浏览器操控").kind(AgentKind.SYSTEM)
                .builtinKey("browser-control").prompt("p").build();
        Agent generic = Agent.builder().id(3L).name("架构师").delegatable(true).prompt("p").build();
        when(repository.findList(any())).thenReturn(List.of(plain, builtin, generic));

        ClientException error = assertThrows(ClientException.class,
                () -> service.batchDel(batchDelete(List.of(1L, 2L, 3L))));

        assertTrue(error.getMessage().contains("浏览器操控"), "拒绝文案要点名是哪一个被挡住了");
        assertTrue(error.getMessage().contains("架构师"));
        verify(repository, never()).deleteByIds(any());
        verify(repository, never()).delete(any());
    }

    @Test
    @DisplayName("批量删除：有一个勾选项仍被会话引用就整批拒掉，且引用计数只查一次")
    void batchDelRejectsWhenAnyAgentIsSessionBound() {
        when(repository.findList(any())).thenReturn(List.of(plainAgent(1L, "甲"), plainAgent(2L, "乙")));
        when(sessionRepository.countByExecutorAgents(anyCollection())).thenReturn(Map.of(2L, 1L));

        ClientException error = assertThrows(ClientException.class, () -> service.batchDel(batchDelete(List.of(1L, 2L))));
        assertTrue(error.getMessage().contains("1 个会话"), "拒绝文案要点名被引用条数：" + error.getMessage());
        verify(sessionRepository, times(1)).countByExecutorAgents(anyCollection());
        verify(repository, never()).deleteByIds(any());
    }

    @Test
    @DisplayName("批量删除：有一个勾选项仍是团队成员就整批拒掉，且团队反查只做一次")
    void batchDelRejectsWhenAnyAgentIsTeamMember() {
        when(repository.findList(any())).thenReturn(List.of(plainAgent(1L, "甲"), plainAgent(2L, "乙")));
        when(teamMembershipQuery.teamNamesByAgentIds(anyCollection()))
                .thenReturn(Map.of(2L, List.of("软件开发团队")));

        ClientException error = assertThrows(ClientException.class,
                () -> service.batchDel(batchDelete(List.of(1L, 2L))));

        assertTrue(error.getMessage().contains("软件开发团队"), "拒绝文案要点名是哪个团队挡住的：" + error.getMessage());
        verify(teamMembershipQuery, times(1)).teamNamesByAgentIds(anyCollection());
        verify(repository, never()).deleteByIds(any());
    }

    @Test
    @DisplayName("批量删除：有标识查不到就整体失败，不得删掉半个批次")
    void batchDelRejectsPartialMissing() {
        when(repository.findList(any())).thenReturn(List.of(plainAgent(1L, "甲")));

        assertThrows(ClientException.class, () -> service.batchDel(batchDelete(List.of(1L, 2L))));
        verify(repository, never()).deleteByIds(any());
    }

    @Test
    @DisplayName("批量删除：未勾选任何智能体直接拒成业务错误")
    void batchDelRejectsEmptySelection() {
        assertThrows(ClientException.class, () -> service.batchDel(batchDelete(List.of())));
        verify(repository, never()).deleteByIds(any());
    }

    @Test
    @DisplayName("更新：思考强度三态写入，自定义强度原样落库，形态不合法拒绍落库")
    void updateHandlesEffortThreeStates() {
        stubValidDependencies();
        Agent existing = Agent.builder().id(1L).name("旧名").modelId(9L).prompt("旧词").build();
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        service.update(effortCommand("low"));
        assertEquals("low", existing.getReasoningEffort());

        // 不传即保持原值：别把「没提交这个字段」当成清除。
        service.update(effortCommand(null));
        assertEquals("low", existing.getReasoningEffort());

        service.update(effortCommand("ultra"));
        assertEquals("ultra", existing.getReasoningEffort(), "命中不了预设的值是自定义强度，原样落库");

        service.update(effortCommand(""));
        assertNull(existing.getReasoningEffort(), "空串表示回到沿用全局设置");

        service.update(effortCommand("medium"));
        ClientException invalid = assertThrows(ClientException.class, () -> service.update(effortCommand("two words")));
        assertTrue(invalid.getMessage().contains("two words"));
        assertEquals("medium", existing.getReasoningEffort(), "非法形态不得改动已存值");
    }

    @Test
    @DisplayName("更新：勾选跟随默认模型时清掉已绑定的模型，不把空模型当成跟随")
    void updateFollowDefaultModelClearsBoundModel() {
        stubValidDependencies();
        Agent existing = Agent.builder().id(1L).name("旧名").modelId(9L).prompt("旧词").build();
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setFollowDefaultModel(true);
        service.update(command);

        assertTrue(existing.isFollowDefaultModel(), "显式勾选跟随默认模型必须落位");
        assertNull(existing.getModelId(), "跟随默认模型与绑定具体模型互斥");
    }

    @Test
    @DisplayName("更新：取消跟随却不给模型拒成业务错误，不得写出未配置态")
    void updateRejectsFollowFalseWithoutModel() {
        stubValidDependencies();
        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setFollowDefaultModel(false);

        ClientException error = assertThrows(ClientException.class, () -> service.update(command));
        assertEquals(Agent.MODEL_REQUIRED_MESSAGE, error.getMessage());
        verify(repository, never()).updateById(any());
    }

    @Test
    @DisplayName("新增：既未绑定模型也没勾选跟随默认模型一律拒掉")
    void addRejectsMissingModelBinding() {
        stubValidDependencies();
        AgentCommand command = validCreate();
        command.setModelId(null);

        ClientException error = assertThrows(ClientException.class, () -> service.add(command));
        assertEquals(Agent.MODEL_REQUIRED_MESSAGE, error.getMessage());
        verify(repository, never()).saveReturningId(any());
    }

    private AgentCommand effortCommand(String effort) {
        AgentCommand command = new AgentCommand();
        command.setId(1L);
        command.setReasoningEffort(effort);
        return command;
    }

    private Agent plainAgent(Long id, String name) {
        return Agent.builder().id(id).name(name).modelId(9L).prompt("p").build();
    }

    private AgentBatchDeleteCommand batchDelete(List<Long> ids) {
        AgentBatchDeleteCommand command = new AgentBatchDeleteCommand();
        command.setIds(ids);
        return command;
    }

    private AgentBatchModelCommand batchCommand(List<Long> ids, Long modelId) {
        AgentBatchModelCommand command = new AgentBatchModelCommand();
        command.setIds(ids);
        command.setModelId(modelId);
        return command;
    }

    @Test
    @DisplayName("分页：非法页码/页大小一律收敛为 1")
    void findPageClampsPaging() {
        IPage<Agent> page = mock(IPage.class);
        when(page.getRecords()).thenReturn(List.of());
        when(repository.queryByPage(anyInt(), anyInt())).thenReturn(page);

        service.findPage(0, 0);

        verify(repository).queryByPage(1, 1);
    }

    @Test
    @DisplayName("预置技能：超上限、重复、目录未启用、不存在一律拒绝；空列表清空且创建时 trim")
    void requireSkillsValidationAndTrimOnCreate() {
        stubValidDependencies();
        when(skillQueryService.enabled()).thenReturn(true);
        when(skillQueryService.listSkills()).thenReturn(List.of(
                new SkillVO("alpha", "a"),
                new SkillVO("beta", "b")));

        AgentCommand tooMany = validCreate();
        tooMany.setRequireSkills(List.of("a", "b", "c", "d"));
        assertThrows(ClientException.class, () -> service.add(tooMany));

        AgentCommand duplicate = validCreate();
        duplicate.setRequireSkills(List.of("alpha", " alpha "));
        assertThrows(ClientException.class, () -> service.add(duplicate));

        AgentCommand missing = validCreate();
        missing.setRequireSkills(List.of("ghost"));
        assertTrue(assertThrows(ClientException.class, () -> service.add(missing)).getMessage().contains("ghost"));

        when(skillQueryService.enabled()).thenReturn(false);
        AgentCommand disabled = validCreate();
        disabled.setRequireSkills(List.of("alpha"));
        assertTrue(assertThrows(ClientException.class, () -> service.add(disabled)).getMessage().contains("未启用技能目录"));

        when(skillQueryService.enabled()).thenReturn(true);
        AgentCommand trimmed = validCreate();
        trimmed.setRequireSkills(List.of(" alpha ", "beta"));
        ArgumentCaptor<Agent> saved = ArgumentCaptor.forClass(Agent.class);
        service.add(trimmed);
        verify(repository).saveReturningId(saved.capture());
        assertEquals(List.of("alpha", "beta"), saved.getValue().getRequireSkills());

        Agent existing = plainAgent(7L, "助手");
        existing.changeRequireSkills(List.of("alpha"));
        when(repository.findById(7L)).thenReturn(Optional.of(existing));
        AgentCommand clear = new AgentCommand();
        clear.setId(7L);
        clear.setRequireSkills(List.of());
        service.update(clear);
        assertEquals(List.of(), existing.getRequireSkills());
    }
}
