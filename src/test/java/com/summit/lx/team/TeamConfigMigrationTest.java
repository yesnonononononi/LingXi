package com.summit.lx.team;

import com.summit.lx.team.domain.model.Team;
import com.summit.lx.team.domain.model.TeamMember;
import com.summit.lx.team.infrastructure.repository.TeamRepositoryImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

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
}
