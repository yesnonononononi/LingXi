package com.summit.lx.team;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.team.api.controller.TeamController;
import com.summit.lx.team.application.command.TeamAgentCommand;
import com.summit.lx.team.application.command.TeamCommand;
import com.summit.lx.team.application.service.impl.TeamServiceImpl;
import com.summit.lx.team.application.service.impl.TeamValidator;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.domain.repository.TeamRepository;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * Team 模块核心能力单测：
 * 验证成员关联记录（含责任分工）的入参拷贝、业务校验、模型更新、视图对象映射与删除功能。
 */
class TeamServiceTest {

    private TeamRepository repository;
    private AgentService agentService;
    private TeamValidator validator;
    private TeamServiceImpl service;
    private TeamController controller;

    @BeforeEach
    void setUp() {
        repository = mock(TeamRepository.class);
        agentService = mock(AgentService.class);
        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        when(settingsProvider.current()).thenReturn(Optional.of(settingsWithTeamSize(10)));
        validator = new TeamValidator(agentService, settingsProvider);
        service = new TeamServiceImpl(repository, validator, agentService);
        controller = new TeamController(service);
    }

    /** 团队规模上限来自设置行（teamSize），测试里直接给一条只有该项有值的投影。 */
    private static SettingsView settingsWithTeamSize(int teamSize) {
        return SettingsView.builder().teamSize(teamSize).build();
    }

    private static TeamAgentCommand member(Long agentId, String responsibility) {
        TeamAgentCommand command = new TeamAgentCommand();
        command.setAgentId(agentId);
        command.setResponsibility(responsibility);
        return command;
    }

    private static List<TeamMember> members(Long... agentIds) {
        return java.util.Arrays.stream(agentIds).map(id -> new TeamMember(id, null)).toList();
    }

    private AgentVO createAgent(Long id, String name) {
        AgentVO agent = new AgentVO();
        agent.setId(id);
        agent.setName(name);
        agent.setStatus(Agent.STATUS_ENABLED);
        agent.setToolList(List.of());
        return agent;
    }

    @Test
    @DisplayName("校验器校验：创建团队时描述超长报错，正常描述通过")
    void testValidatorCreateDescription() {
        when(agentService.queryIn(anyList())).thenReturn(Result.success(List.of(
                createAgent(1L, "Leader"),
                createAgent(2L, "Worker")
        )));

        TeamCommand command = new TeamCommand();
        command.setName("研发协同团队");
        command.setCommanderAgentId(1L);
        command.setTeamAgents(List.of(member(1L, null), member(2L, null)));
        command.setDescription("a".repeat(Team.MAX_DESCRIPTION_LENGTH + 1));

        String error = validator.validateForCreate(command);
        assertNotNull(error);
        assertTrue(error.contains("团队描述长度不能超过"));

        command.setDescription("这是一个合法的团队描述，明确团队分工与职责。");
        String pass = validator.validateForCreate(command);
        assertNull(pass);

        command.setRules("r".repeat(Team.MAX_RULES_LENGTH + 1));
        String rulesError = validator.validateForCreate(command);
        assertNotNull(rulesError);
        assertTrue(rulesError.contains("团队规则长度不能超过"));
    }

    @Test
    @DisplayName("校验器校验：成员责任分工超长被拒，正常责任通过")
    void testValidatorResponsibilityLength() {
        when(agentService.queryIn(anyList())).thenReturn(Result.success(List.of(
                createAgent(1L, "Leader"),
                createAgent(2L, "Worker")
        )));

        TeamCommand command = new TeamCommand();
        command.setName("研发协同团队");
        command.setCommanderAgentId(1L);
        command.setTeamAgents(List.of(member(1L, null),
                member(2L, "责".repeat(Team.MAX_RESPONSIBILITY_LENGTH + 1))));

        String error = validator.validateForCreate(command);
        assertNotNull(error);
        assertTrue(error.contains("成员责任分工长度不能超过"));

        command.setTeamAgents(List.of(member(1L, "交付总监"), member(2L, "责".repeat(Team.MAX_RESPONSIBILITY_LENGTH))));
        assertNull(validator.validateForCreate(command));
    }

    @Test
    @DisplayName("校验器校验：更新团队时描述超长报错，合法描述通过")
    void testValidatorUpdateDescription() {
        TeamCommand command = new TeamCommand();
        command.setId(10L);
        command.setDescription("b".repeat(Team.MAX_DESCRIPTION_LENGTH + 1));

        String error = validator.validateForUpdate(command);
        assertNotNull(error);
        assertTrue(error.contains("团队描述长度不能超过"));

        command.setDescription("更新后的描述");
        String pass = validator.validateForUpdate(command);
        assertNull(pass);
    }

    @Test
    @DisplayName("新增团队时描述与成员关联记录一路落到模型")
    void testControllerAddWithDescription() {
        when(agentService.queryIn(anyList())).thenReturn(Result.success(List.of(
                createAgent(1L, "Leader"),
                createAgent(2L, "Worker")
        )));

        TeamCommand request = new TeamCommand();
        request.setName("架构组");
        request.setDescription("负责微服务设计与重构");
        request.setRules("提交前必须编译通过");
        request.setCommanderAgentId(1L);
        request.setTeamAgents(List.of(member(1L, "交付总监"), member(2L, "架构师")));

        Result<Void> result = controller.add(request);
        assertEquals(1, result.getCode());

        ArgumentCaptor<Team> captor = ArgumentCaptor.forClass(Team.class);
        verify(repository).save(captor.capture());
        Team saved = captor.getValue();
        assertEquals("架构组", saved.getName());
        assertEquals("负责微服务设计与重构", saved.getDescription());
        assertEquals("提交前必须编译通过", saved.getRules());
        assertEquals(1L, saved.getCommanderAgentId());
        assertEquals(List.of(new TeamMember(1L, "交付总监"), new TeamMember(2L, "架构师")), saved.getMembers());
    }

    @Test
    @DisplayName("更新团队描述与字段时，正确驱动模型方法更新")
    void testUpdateTeamDescription() {
        Team existing = Team.builder()
                .id(10L)
                .name("旧团队名")
                .description("旧描述")
                .rules("旧规则")
                .commanderAgentId(1L)
                .members(members(1L, 2L))
                .build();
        when(repository.findById(10L)).thenReturn(Optional.of(existing));

        TeamCommand request = new TeamCommand();
        request.setId(10L);
        request.setName("新团队名");
        request.setDescription("新描述内容");
        request.setRules("新规则内容");

        Result<Void> result = controller.update(request);
        assertEquals(1, result.getCode());

        ArgumentCaptor<Team> captor = ArgumentCaptor.forClass(Team.class);
        verify(repository).updateById(captor.capture());
        Team updated = captor.getValue();
        assertEquals("新团队名", updated.getName());
        assertEquals("新描述内容", updated.getDescription());
        assertEquals("新规则内容", updated.getRules());
    }

    @Test
    @DisplayName("查询团队详情时，TeamVO 正确包含团队描述、管理者名称与成员责任")
    void testFindByIdWithDescription() {
        Team existing = Team.builder()
                .id(10L)
                .name("前端开发组")
                .description("负责灵犀界面开发")
                .commanderAgentId(1L)
                .members(List.of(new TeamMember(1L, "交付总监"), new TeamMember(2L, "架构师")))
                .build();
        when(repository.findById(10L)).thenReturn(Optional.of(existing));
        when(agentService.queryIn(anyList())).thenReturn(Result.success(List.of(
                createAgent(1L, "LeaderAgent"),
                createAgent(2L, "WorkerAgent")
        )));

        Result<TeamVO> result = controller.findById(10L);
        assertEquals(1, result.getCode());
        TeamVO vo = result.getData();
        assertNotNull(vo);
        assertEquals("前端开发组", vo.getName());
        assertEquals("负责灵犀界面开发", vo.getDescription());
        assertEquals(1L, vo.getCommanderAgentId());
        assertEquals("LeaderAgent", vo.getCommanderName());
        assertEquals(2, vo.getTeamAgents().size());
        assertEquals("架构师", vo.getTeamAgents().get(1).getResponsibility());
        assertEquals("WorkerAgent", vo.getTeamAgents().get(1).getAgent().getName());
        assertEquals(2, vo.getAgents().size());
    }

    @Test
    @DisplayName("分页查询团队时，TeamVO 正确包含团队描述")
    void testFindPageWithDescription() {
        Team team1 = Team.builder()
                .id(1L)
                .name("算法组")
                .description("负责推荐系统优化")
                .commanderAgentId(10L)
                .members(members(10L))
                .build();
        IPage<Team> pageMock = new Page<>(1, 10, 1);
        pageMock.setRecords(List.of(team1));
        when(repository.queryByPage(anyInt(), anyInt())).thenReturn(pageMock);
        when(agentService.queryIn(anyList())).thenReturn(Result.success(List.of(
                createAgent(10L, "AlgoLead")
        )));

        Result<PageResult<TeamVO>> result = controller.listPage(1, 10);
        assertEquals(1, result.getCode());
        PageResult<TeamVO> pageResult = result.getData();
        assertEquals(1, pageResult.getRecords().size());
        TeamVO vo = pageResult.getRecords().iterator().next();
        assertEquals("算法组", vo.getName());
        assertEquals("负责推荐系统优化", vo.getDescription());
        assertEquals("AlgoLead", vo.getCommanderName());
    }

    @Test
    @DisplayName("根据 ID 删除团队时调用仓储删除接口")
    void testDelById() {
        Team team = Team.builder().id(99L).name("测试团队").build();
        when(repository.findById(99L)).thenReturn(Optional.of(team));

        Result<Void> result = controller.delById(99L);
        assertEquals(1, result.getCode());
        verify(repository).delete(team);
    }
}
