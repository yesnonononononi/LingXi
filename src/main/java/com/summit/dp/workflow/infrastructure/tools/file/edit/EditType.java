package com.summit.dp.workflow.infrastructure.tools.file.edit;

import com.summit.dp.workflow.infrastructure.tools.arguments.EditOperation;
import lombok.Getter;

/** 局部编辑类型；声明顺序即错误文案与 Schema 枚举的顺序，两处不能各排一套。 */
@Getter
public enum EditType {
    REPLACE,
    DELETE,
    INSERT_BEFORE,
    INSERT_AFTER;

    /**
     * 解析一处编辑的类型：显式 op 优先，缺省时按字段组合推断。
     *
     * <p>只推断字段能唯一确定的情形：给了 newText 是替换，只给 oldText 是删除。
     * 插入方向没有字段能表达——同一组 anchor + newText 对应前后两个落点，只能由调用方写明。</p>
     */
    public static EditType resolve(EditOperation edit) {
        if (edit.op() != null) {
            if (edit.op().isBlank()) {
                throw new IllegalArgumentException("编辑类型 op 不能为空，可选：" + choices());
            }
            return fromString(edit.op());
        }
        boolean hasAnchor = hasText(edit.anchor());
        boolean hasOldText = hasText(edit.oldText());
        if (hasAnchor && hasOldText) {
            throw new IllegalArgumentException("anchor 与 oldText 只能给一个：替换/删除用 oldText，插入用 anchor");
        }
        if (hasOldText) {
            return edit.newText() == null ? DELETE : REPLACE;
        }
        if (hasAnchor) {
            throw new IllegalArgumentException("插入方向无法从字段推断，请写 op: INSERT_BEFORE 或 INSERT_AFTER");
        }
        throw new IllegalArgumentException("每处编辑至少要给 oldText（替换/删除）或 anchor（插入），或直接写 op");
    }

    public static EditType fromString(String type) {
        for (EditType value : values()) {
            if (value.name().equalsIgnoreCase(type)) {
                return value;
            }
        }
        throw new IllegalArgumentException("不支持的编辑类型: " + type + "，可选：" + choices());
    }

    /** 合法取值的可读清单：错误文案与 Schema 描述共用同一份来源，不另行硬编码。 */
    public static String choices() {
        return java.util.Arrays.stream(values()).map(Enum::name).collect(java.util.stream.Collectors.joining(" / "));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
