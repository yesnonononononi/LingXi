package com.summit.dp.session.domain.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SessionNameRulesTest {

    @Test
    void usesAttachmentNameWhenTextAndImagesAreEmpty() {
        assertTrue(SessionNameRules.canName("", 0, 1));
        assertEquals("back.pdf", SessionNameRules.toName("", 0, List.of("back.pdf")));

        String multi = SessionNameRules.toName("   ", 0, List.of("设计方案说明书.pdf", "附录.docx"));
        assertTrue(multi.endsWith(" 等2个文件"), "多附件应标出总文件数: " + multi);
        assertTrue(multi.codePointCount(0, multi.length()) <= SessionNameRules.NAME_MAX_CODE_POINTS);
    }

    @Test
    void prefersUserTextOverAttachmentNames() {
        assertEquals("帮我看下重点", SessionNameRules.toName("帮我看下重点", 0, List.of("back.pdf")));
    }
}
