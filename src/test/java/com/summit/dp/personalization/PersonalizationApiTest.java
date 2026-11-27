package com.summit.dp.personalization;

import com.summit.dp.personalization.api.controller.PersonalizationController;
import com.summit.dp.personalization.application.command.PersonalizationCommand;
import com.summit.dp.personalization.application.service.impl.PersonalizationServiceImpl;
import com.summit.dp.personalization.domain.model.ReplyStylePreset;
import com.summit.dp.personalization.infrastructure.repository.PersonalizationRepositoryImpl;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PersonalizationApiTest {
    @TempDir Path directory;

    @Test
    void currentCreatesRealRecordAndOptionsExposeSubmissionValues() throws Exception {
        Path path = directory.resolve("blank-machine/config/personalization.json");
        assertFalse(Files.exists(path.getParent()));
        PersonalizationServiceImpl service = new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString()));
        MockMvc mvc = createMvc(service);
        mvc.perform(get("/personalization/current")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("1"))
                .andExpect(jsonPath("$.data.replyStyle").value(""))
                .andExpect(jsonPath("$.data.title").value(""))
                .andExpect(jsonPath("$.data.commonAgentName").value(""))
                .andExpect(jsonPath("$.data.customInstruction").value(""));
        assertTrue(Files.exists(path));
        PersonalizationRepositoryImpl reopened = new PersonalizationRepositoryImpl(path.toString());
        assertEquals(1, reopened.queryByPage(1, 10).getTotal());
        createMvc(new PersonalizationServiceImpl(reopened)).perform(get("/personalization/current"))
                .andExpect(jsonPath("$.data.id").value("1"))
                .andExpect(jsonPath("$.data.replyStyle").value(""));
        assertEquals(1, reopened.queryByPage(1, 10).getTotal());
        mvc.perform(get("/personalization/reply-styles")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].value").value("DEFAULT"))
                .andExpect(jsonPath("$.data[1].value").value("PROFESSIONAL_STRICT"))
                .andExpect(jsonPath("$.data[1].label").value("专业严谨"));
    }

    @Test
    void saveReloadAndClearAllOptionalFieldsThroughHttp() throws Exception {
        Path path = directory.resolve("personalization.json");
        PersonalizationServiceImpl service = new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString()));
        service.current();
        MockMvc mvc = createMvc(service);
        mvc.perform(post("/personalization/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"1\",\"title\":\"小林\",\"commonAgentName\":\"灵犀\",\"replyStyle\":\"用东北话，先结论后理由\",\"customInstruction\":\"先给结论\\n再解释\"}"))
                .andExpect(jsonPath("$.code").value(1));
        MockMvc reopened = createMvc(new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString())));
        reopened.perform(get("/personalization/current"))
                .andExpect(jsonPath("$.data.title").value("小林"))
                .andExpect(jsonPath("$.data.commonAgentName").value("灵犀"))
                .andExpect(jsonPath("$.data.replyStyle").value("用东北话，先结论后理由"))
                .andExpect(jsonPath("$.data.customInstruction").value("先给结论\n再解释"));
        mvc.perform(post("/personalization/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"1\",\"title\":\"\",\"commonAgentName\":\"\",\"customInstruction\":\"\"}"))
                .andExpect(jsonPath("$.code").value(1));
        reopened.perform(get("/personalization/current"))
                .andExpect(jsonPath("$.data.title").value(""))
                .andExpect(jsonPath("$.data.commonAgentName").value(""))
                .andExpect(jsonPath("$.data.customInstruction").value(""))
                .andExpect(jsonPath("$.data.replyStyle").value("用东北话，先结论后理由"));
    }

    @Test
    void overlongStyleDoesNotPersistOtherChanges() throws Exception {
        Path path = directory.resolve("personalization.json");
        PersonalizationServiceImpl service = new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString()));
        service.current();
        String before = Files.readString(path);
        ClientException tooLong = assertThrows(ClientException.class, () -> service.update(PersonalizationCommand.builder()
                .id(1L).title("未保存").replyStyle("风".repeat(2001)).build()));
        assertTrue(tooLong.getMessage().contains("回复风格长度"));
        assertEquals(before, Files.readString(path));
        assertThrows(ClientException.class, () -> service.update(null));
        assertThrows(ClientException.class, () -> service.findById(null));
    }

    @Test
    void legacyPresetNameInStoredJsonIsResolvedToItsContentOnRead() throws Exception {
        Path path = directory.resolve("personalization.json");
        Files.writeString(path, "[{\"id\":\"1\",\"replyStyle\":\"DIRECT\"}]");
        createMvc(new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString())))
                .perform(get("/personalization/current"))
                .andExpect(jsonPath("$.data.replyStyle").value(ReplyStylePreset.DIRECT.getContent()));
    }

    @Test
    void shortcutsPersistAndReloadWithExactText() throws Exception {
        Path path = directory.resolve("personalization.json");
        PersonalizationServiceImpl service = new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString()));
        service.current();
        MockMvc mvc = createMvc(service);
        mvc.perform(post("/personalization/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"1\",\"shortcuts\":{\"toggleSidebar\":\"Mod+B\",\"togglePreview\":\"Mod+\\\\\","
                        + "\"sendMessage\":\"Enter\",\"insertNewline\":\"Shift+Enter\"}}"))
                .andExpect(jsonPath("$.code").value(1));
        createMvc(new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString())))
                .perform(get("/personalization/current"))
                .andExpect(jsonPath("$.data.shortcuts.toggleSidebar").value("Mod+B"))
                .andExpect(jsonPath("$.data.shortcuts.togglePreview").value("Mod+\\"))
                .andExpect(jsonPath("$.data.shortcuts.sendMessage").value("Enter"))
                .andExpect(jsonPath("$.data.shortcuts.insertNewline").value("Shift+Enter"));
    }

    @Test
    void conflictingOrBlankShortcutsAreRejectedWithoutTouchingTheFile() throws Exception {
        Path path = directory.resolve("personalization.json");
        PersonalizationServiceImpl service = new PersonalizationServiceImpl(new PersonalizationRepositoryImpl(path.toString()));
        service.current();
        String before = Files.readString(path);
        // 归一化后同一组合（大小写 / 修饰键顺序不同）必须判为冲突
        ClientException duplicate = assertThrows(ClientException.class, () -> service.update(PersonalizationCommand.builder()
                .id(1L).shortcuts(Map.of("toggleSidebar", "Mod+Shift+K", "newSession", "shift+mod+k")).build()));
        assertTrue(duplicate.getMessage().contains("快捷键冲突"));
        assertThrows(ClientException.class, () -> service.update(PersonalizationCommand.builder()
                .id(1L).shortcuts(Map.of("toggleSidebar", "   ")).build()));
        assertThrows(ClientException.class, () -> service.update(PersonalizationCommand.builder()
                .id(1L).shortcuts(Map.of(" ", "Mod+B")).build()));
        assertThrows(ClientException.class, () -> service.update(PersonalizationCommand.builder()
                .id(1L).shortcuts(Map.of("toggleSidebar", "Mod+" + "X".repeat(60))).build()));
        assertEquals(before, Files.readString(path));
    }

    private MockMvc createMvc(PersonalizationServiceImpl service) {
        return MockMvcBuilders.standaloneSetup(new PersonalizationController(service))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new JsonConfig().objectMapper())).build();
    }
}
