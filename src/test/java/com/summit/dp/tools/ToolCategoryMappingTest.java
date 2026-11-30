package com.summit.dp.tools;

import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.tools.application.vo.ToolCategory;
import com.summit.dp.tools.application.vo.ToolVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具配置分组的登记守卫：漏登记不会让工具消失，只会静默掉进「其它」组并排到最后，
 * 界面上看不出来 —— 所以由反射遍历 {@link ToolCatalog} 里全部工具名常量兜住。
 */
class ToolCategoryMappingTest {

    /** 只用到默认方法 {@link ToolCatalog#categoryOf}，运行期集合给空即可。 */
    private final ToolCatalog catalog = new ToolCatalog() {
        @Override
        public Set<String> names() {
            return Set.of();
        }

        @Override
        public Set<String> readOnlyNames() {
            return Set.of();
        }
    };

    @Test
    void everyDeclaredToolNameHasItsOwnCategory() throws IllegalAccessException {
        List<String> toolNames = new ArrayList<>();
        for (Field field : ToolCatalog.class.getDeclaredFields()) {
            if (field.getType() == String.class && Modifier.isStatic(field.getModifiers())) {
                toolNames.add((String) field.get(null));
            }
        }
        assertFalse(toolNames.isEmpty(), "工具名常量一个都没读到，反射口径已失效");

        for (String toolName : toolNames) {
            assertNotEquals(ToolCategory.OTHER, catalog.categoryOf(toolName), toolName + " 未登记配置分组");
        }
    }

    @Test
    void unknownAndBlankNamesFallBackToOther() {
        assertNotEquals(ToolCategory.OTHER, catalog.categoryOf(ToolCatalog.READ_FILE));
        assertTrue(catalog.categoryOf("mcp_browser_click") == ToolCategory.OTHER);
        assertTrue(catalog.categoryOf(null) == ToolCategory.OTHER);
        assertTrue(catalog.categoryOf("  ") == ToolCategory.OTHER);
    }

    /** 前端靠判别码分段：一旦回退成枚举常量名（FILE_SYSTEM），分组会整体掉进「其它」。 */
    @Test
    void categoryIsSerializedAsItsCode() throws Exception {
        String json = new ObjectMapper().writeValueAsString(
                new ToolVO(ToolCatalog.READ_FILE, "读取文件", true, ToolCategory.FILE_SYSTEM));
        assertTrue(json.contains("\"category\":\"file-system\""), json);
    }
}
