package com.summit.lx.workflow.infrastructure.tools.file.edit;

import com.summit.lx.workflow.infrastructure.tools.arguments.EditOperation;
import lombok.Getter;

import java.util.Arrays;
import java.util.stream.Collectors;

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
                throw new IllegalArgumentException("Edit operation op cannot be empty; valid options: " + choices());
            }
            return fromString(edit.op());
        }
        boolean hasAnchor = hasText(edit.anchor());
        boolean hasOldText = hasText(edit.oldText());
        if (hasAnchor && hasOldText) {
            throw new IllegalArgumentException("Provide only one of anchor or oldText: use oldText for replace/delete, or anchor for insertion");
        }
        if (hasOldText) {
            return edit.newText() == null ? DELETE : REPLACE;
        }
        if (hasAnchor) {
            throw new IllegalArgumentException("Insertion direction cannot be inferred from fields; specify op: INSERT_BEFORE or INSERT_AFTER");
        }
        throw new IllegalArgumentException("Each edit must provide at least oldText (replace/delete) or anchor (insert), or specify op explicitly");
    }

    public static EditType fromString(String type) {
        for (EditType value : values()) {
            if (value.name().equalsIgnoreCase(type)) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unsupported edit operation: " + type + "; valid options: " + choices());
    }

    /** 合法取值的可读清单：错误文案与 Schema 描述共用同一份来源，不另行硬编码。 */
    public static String choices() {
        return Arrays.stream(values()).map(Enum::name).collect(Collectors.joining(" / "));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
