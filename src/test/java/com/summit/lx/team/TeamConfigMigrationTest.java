package com.summit.lx.team;

import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.infrastructure.repository.TeamRepositoryImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code teams.json} 历史格式的一次性收敛：成员关联记录、退休列、坏时间戳。
 */
class TeamConfigMigrationTest {

    @TempDir
    Path dir;

    /** 历史文件：成员是逗号串、带已退休的 status、时间戳是「毫秒当秒」写出的天文年份。 */
    private static final String LEGACY_FILE = """
            [ {
              "id" : 2,
              "name" : "软件开发团队",
              "commanderAgentId" : 10,
              "agentIds" : "6,7,10",
              "status" : 1,
              "description" : "遵循 SOP 的软件开发团队",
              "createTime" : "+58738-09-12T21:34:22Z",
              "updateTime" : "+58805-12-23T20:19:00Z"
            } ]
            """;

    private Path teamsFile(String content) throws IOException {
        Path file = dir.resolve("teams.json");
        Files.writeString(file, content);
        return file;
    }

    @Test
    @DisplayName("历史文件：id 串转关联记录、status 删掉、坏时间戳还原成原始时刻")
    void legacyRecordIsConvertedOnOpen() throws IOException {
        Path file = teamsFile(LEGACY_FILE);

        Team team = new TeamRepositoryImpl(file.toString()).findById(2L).orElseThrow();

        assertEquals(List.of(6L, 7L, 10L), team.getMembers().stream().map(TeamMember::agentId).toList());
        assertNull(team.getMembers().get(0).responsibility(), "迁移不编造责任分工，留空等用户补");
        assertEquals(10L, team.getCommanderAgentId());
        assertEquals(Instant.ofEpochMilli(Instant.parse("+58738-09-12T21:34:22Z").getEpochSecond()),
                team.getCreateAt(), "毫秒被当秒写出的时间戳要按毫秒读回来，而不是抹成迁移时刻");
        assertEquals(Instant.ofEpochMilli(Instant.parse("+58805-12-23T20:19:00Z").getEpochSecond()),
                team.getUpdateAt());

        String rewritten = Files.readString(file);
        assertFalse(rewritten.contains("agentIds"), "旧成员键必须从文件里消失：" + rewritten);
        assertFalse(rewritten.contains("status"), "退休列必须从文件里消失：" + rewritten);
        assertTrue(rewritten.contains("teamAgents"), "新结构必须落盘：" + rewritten);
    }

    @Test
    @DisplayName("已是新结构的文件：再开一次不再改写")
    void convertedFileIsLeftUntouched() throws IOException {
        Path file = teamsFile(LEGACY_FILE);
        new TeamRepositoryImpl(file.toString());
        String afterFirstOpen = Files.readString(file);

        new TeamRepositoryImpl(file.toString());

        assertEquals(afterFirstOpen, Files.readString(file), "幂等判据是文件里已无 legacy 键与坏时间戳，不该反复重写");
    }

    @Test
    @DisplayName("时间戳本来就合理的旧记录：只转成员，不拿迁移时刻覆盖正常时间")
    void saneTimestampsSurviveMigration() throws IOException {
        Path file = teamsFile("""
                [ { "id" : 2, "name" : "队", "commanderAgentId" : 6, "agentIds" : "6",
                    "createTime" : "2026-01-02T03:04:05Z", "updateTime" : "2026-02-03T04:05:06Z" } ]
                """);

        Team team = new TeamRepositoryImpl(file.toString()).findById(2L).orElseThrow();

        assertEquals(Instant.parse("2026-01-02T03:04:05Z"), team.getCreateAt());
        assertEquals(Instant.parse("2026-02-03T04:05:06Z"), team.getUpdateAt());
        assertFalse(Files.readString(file).contains("agentIds"), "成员转换必须真的落盘，不能因时间戳无需修正就不写回");
    }

    @Test
    @DisplayName("历史 id 串里的重复成员只落一条关联记录")
    void duplicatedLegacyIdsCollapseIntoOneRecord() throws IOException {
        Path file = teamsFile("""
                [ { "id" : 2, "name" : "队", "commanderAgentId" : 6, "agentIds" : "6, 7, 6" } ]
                """);

        Team team = new TeamRepositoryImpl(file.toString()).findById(2L).orElseThrow();

        assertEquals(List.of(6L, 7L), team.getMembers().stream().map(TeamMember::agentId).toList());
        assertNotNull(team.getCreateAt(), "缺失的时间戳要落成迁移时刻，不能留空");
        assertNotNull(team.getUpdateAt());
    }

    @Test
    @DisplayName("已是新结构的文件：即使牌版不同也不重写")
    void alreadyMigratedFileIsNeverRewritten() throws IOException {
        String content = "[{\"id\":2,\"name\":\"队\",\"commanderAgentId\":6,"
                + "\"teamAgents\":[{\"agentId\":6,\"responsibility\":null}],"
                + "\"createTime\":\"2026-01-02T03:04:05Z\",\"updateTime\":\"2026-02-03T04:05:06Z\"}]";
        Path file = teamsFile(content);

        new TeamRepositoryImpl(file.toString());

        assertEquals(content, Files.readString(file), "无事可做时不得拿迁移器的牌版重写用户的文件");
    }

    @Test
    @DisplayName("teamAgents 为显式 null 时仍按 agentIds 转成关联记录，不丢成员")
    void explicitNullTeamAgentsDoesNotSwallowLegacyMembers() throws IOException {
        Path file = teamsFile("""
                [ { "id" : 2, "name" : "队", "commanderAgentId" : 6,
                    "agentIds" : "6,7", "teamAgents" : null } ]
                """);

        Team team = new TeamRepositoryImpl(file.toString()).findById(2L).orElseThrow();

        assertEquals(List.of(6L, 7L), team.getMembers().stream().map(TeamMember::agentId).toList());
    }

    @Test
    @DisplayName("agentIds 不是 id 字符串：迁移直接失败，原文件一字不改")
    void nonTextLegacyIdsFailWithoutTouchingTheFile() throws IOException {
        String content = """
                [ { "id" : 2, "name" : "队", "commanderAgentId" : 6, "agentIds" : [6, 7] } ]
                """;
        Path file = teamsFile(content);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> new TeamRepositoryImpl(file.toString()));

        assertTrue(failure.getCause() instanceof IllegalArgumentException,
                "要报出是 agentIds 形态不对，而不是笼统的读写异常：" + failure.getCause());
        assertEquals(content, Files.readString(file), "迁移失败不得留下半成品文件");
    }

    @Test
    @DisplayName("Spring 容器能通过 @Value 唯一构造器实例化 TeamRepositoryImpl")
    void springContainerInstantiatesTeamRepositoryImpl() throws IOException {
        Path file = teamsFile(LEGACY_FILE);
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("test", Map.of("lingxi.config.team.path", file.toString())));
            context.register(TeamRepositoryImpl.class);
            context.refresh();

            TeamRepositoryImpl repository = context.getBean(TeamRepositoryImpl.class);
            Team team = repository.findById(2L).orElseThrow();
            assertEquals(List.of(6L, 7L, 10L), team.getMembers().stream().map(TeamMember::agentId).toList());
        }
    }
}
