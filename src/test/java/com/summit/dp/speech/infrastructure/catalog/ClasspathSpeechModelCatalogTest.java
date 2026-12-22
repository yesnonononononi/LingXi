package com.summit.dp.speech.infrastructure.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 语音清单的加载契约：制品字段按 json 原样落进共享的 ArtifactSpec。 */
class ClasspathSpeechModelCatalogTest {

    @Test
    void catalogLoadsDeclaredRuleFstsFromManifest() {
        ClasspathSpeechModelCatalog catalog = new ClasspathSpeechModelCatalog(new ObjectMapper());

        assertEquals(List.of("phone.fst", "date.fst", "number.fst", "new_heteronym.fst"),
                catalog.findModel("vits-melo-tts-zh_en").orElseThrow().artifacts().ruleFsts());
        assertEquals(List.of("rule.fst"),
                catalog.findModel("vits-icefall-zh-aishell3").orElseThrow().artifacts().ruleFsts());
    }
}
