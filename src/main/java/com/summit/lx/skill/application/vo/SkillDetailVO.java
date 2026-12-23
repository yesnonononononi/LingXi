package com.summit.lx.skill.application.vo;

/**
 * Skill 详情：清单条目之外的正文与入口文件位置。
 *
 * <p>正文只在用户点开某个技能时单独查询，不随清单下发 —— 清单被输入区「+」菜单反复拉取，
 * 每次带上整个技能库的正文等于把一份静态数据读成常量开销。</p>
 *
 * @param name        技能名（元信息里的 name，同名由靠前的根胜出）
 * @param description 一句话描述，可能为空
 * @param path        生效那份 SKILL.md 的绝对路径
 * @param content     SKILL.md 原文（含元信息头）
 */
public record SkillDetailVO(String name, String description, String path, String content) {
}
