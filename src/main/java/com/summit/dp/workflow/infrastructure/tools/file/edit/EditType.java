package com.summit.dp.workflow.infrastructure.tools.file.edit;

import lombok.Getter;

@Getter
public enum EditType {
    INSERT_AFTER,
    INSERT_BEFORE,
    DELETE,
    REPLACE;
    public static EditType fromString(String type){
        for (EditType value : values()) {
            if (value.name().equalsIgnoreCase(type)) {
                return value;
            }
        }
        throw new IllegalArgumentException("不支持的文件编辑类型: " + type + "，可选：" + choices());
    }

    /** 合法取值的可读清单：错误文案与 Schema 描述共用同一份来源，不另行硬编码。 */
    public static String choices() {
        return java.util.Arrays.stream(values()).map(Enum::name).collect(java.util.stream.Collectors.joining(" / "));
    }
}
