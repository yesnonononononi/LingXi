package com.summit.lx.team.domain.model;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Team 领域模型 */
@Builder
@Getter
public class Team {

    /** 名称最大长度 */
    public static final int NAME_MAX_LENGTH = 100;
    /** 成员数量上限的缺省值；实际上限由设置页的 {@code teamSize} 决定，这里只作兜底 */
    public static final int MAX_MEMBER_SIZE = 10;

    public static final int MAX_DESCRIPTION_LENGTH = 1000;

    /** 团队规则上限：这一列会整段注入全员提示词，给得比展示用的描述宽 */
    public static final int MAX_RULES_LENGTH = 2000;

    /** 头像最大长度（Emoji 或图片 URL） */
    public static final int MAX_AVATAR_LENGTH = 255;

    /** 成员责任分工最大长度 */
    public static final int MAX_RESPONSIBILITY_LENGTH = 100;

    private final Long id;
    private final Long uid;
    private String name;
    /** 指挥者 Agent ID */
    private Long commanderAgentId;
    /** 成员关联记录（含指挥者），顺序即团队成员顺序 */
    private List<TeamMember> members;

    private final Instant createAt;

    private String description;

    /** 团队规则：全员提示词里唯一被注入的团队列，与只作展示的描述分开 */
    private String rules;

    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;

    private Instant updateAt;


    public void changeDescription(String description){
        if(description == null) throw new IllegalArgumentException("Description is null");
        if(description.length() > MAX_DESCRIPTION_LENGTH) throw new IllegalArgumentException("Description is too long");
        this.description = description;
        update();
    }

    public void changeRules(String rules){
        if(rules == null) throw new IllegalArgumentException("Rules is null");
        if(rules.length() > MAX_RULES_LENGTH) throw new IllegalArgumentException("Rules is too long");
        this.rules = rules;
        update();
    }

    public void changeName(String name){
        if(name == null || name.length() > NAME_MAX_LENGTH) throw new IllegalArgumentException("Invalid team name: " + name);
        this.name = name;
        update();
    }

    /** 头像允许清空（传空串即清除），口径与 {@link #changeDescription} 一致（违规抛异常）。 */
    public void changeAvatar(String avatar){
        if(avatar == null) throw new IllegalArgumentException("Avatar is null");
        if(avatar.length() > MAX_AVATAR_LENGTH) throw new IllegalArgumentException("Avatar is too long");
        this.avatar = avatar.isEmpty() ? null : avatar;
        update();
    }

    public void changeCommanderAgentId(Long commanderAgentId){
        if(commanderAgentId == null) throw new IllegalArgumentException("Commander agent id is null");
        this.commanderAgentId = commanderAgentId;
        update();
    }

    /**
     * 整批替换成员关联记录。
     *
     * <p>上限由调用方传入（设置行的 teamSize），不能在域内写死 —— 写死会让「设置改大了」在更新路径上被拒。
     * 单条记录的空标识与责任长度由 {@link TeamMember} 守住。</p>
     */
    public void changeMembers(List<TeamMember> members, int maxMemberSize){
        if(members == null) throw new IllegalArgumentException("Members is null");
        if(members.isEmpty()) throw new IllegalArgumentException("Members is empty");
        if(members.size() > maxMemberSize) throw new IllegalArgumentException("Team member size exceeds the limit: " + maxMemberSize);
        for (TeamMember member : members) {
            if (member == null || member.agentId() == null) throw new IllegalArgumentException("Member agent id is null");
        }
        this.members = new ArrayList<>(members);
        update();
    }

    private void update(){
        this.updateAt = Instant.now();
    }
}
