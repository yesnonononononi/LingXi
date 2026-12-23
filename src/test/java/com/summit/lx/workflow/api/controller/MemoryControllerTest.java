package com.summit.lx.workflow.api.controller;

import com.summit.lx.shared.utils.TokenEstimatorTestSupport;
import com.summit.lx.workflow.application.memory.UserMemoryQueryService;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workflow.infrastructure.memory.MemorySettings;
import com.summit.lx.workflow.infrastructure.memory.UserMemoryStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 用户级记忆只读接口：设置页「记忆」分栏据此展示磁盘正文与 token 用量。
 */
class MemoryControllerTest {

    @TempDir
    Path directory;

    @Test
    void returnsStoredContentWithTokenUsage() throws Exception {
        Path memory = directory.resolve("user/memory.md");
        Files.createDirectories(memory.getParent());
        String content = "- 回答用中文\n- 提交信息写英文\n";
        Files.writeString(memory, content, StandardCharsets.UTF_8);

        mvc(memory, 3000).perform(get("/memory/user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.content").value(content))
                .andExpect(jsonPath("$.data.tokens").value(content.length()))
                .andExpect(jsonPath("$.data.maxTokens").value(3000));
    }

    @Test
    void missingFileIsEmptyContentInsteadOfError() throws Exception {
        Path missing = directory.resolve("never-written/memory.md");

        mvc(missing, 3000).perform(get("/memory/user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1))
                .andExpect(jsonPath("$.data.content").value(""))
                .andExpect(jsonPath("$.data.tokens").value(0))
                .andExpect(jsonPath("$.data.maxTokens").value(3000));
    }

    /** 超限时展示框仍给磁盘原文：截断只发生在注入请求时，接口与文件都是一份真相。 */
    @Test
    void overLimitMemoryIsReturnedUntruncated() throws Exception {
        Path memory = directory.resolve("user/memory.md");
        Files.createDirectories(memory.getParent());
        String content = "第一条规则\n第二条规则\n";
        Files.writeString(memory, content, StandardCharsets.UTF_8);

        mvc(memory, 8).perform(get("/memory/user"))
                .andExpect(jsonPath("$.data.content").value(content))
                .andExpect(jsonPath("$.data.tokens").value(content.length()))
                .andExpect(jsonPath("$.data.maxTokens").value(8));
    }

    private MockMvc mvc(Path location, int maxTokens) {
        MemorySettings settings = new MemorySettings();
        settings.getUser().setLocation(location.toString());
        settings.getUser().setMaxTokens(maxTokens);
        UserMemoryQueryService service = new UserMemoryQueryService(
                new UserMemoryStore(settings), TokenEstimatorTestSupport.charCount());
        return MockMvcBuilders.standaloneSetup(new MemoryController(service))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new JsonConfig().objectMapper()))
                .build();
    }
}
