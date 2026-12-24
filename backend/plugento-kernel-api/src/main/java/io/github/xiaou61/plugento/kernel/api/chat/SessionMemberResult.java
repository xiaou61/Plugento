package io.github.xiaou61.plugento.kernel.api.chat;

/** 添加/共享成员的结果：created=true 为新增成员，false 为已存在成员按改角色处理。 */
public record SessionMemberResult(SessionMembersView members, boolean created) {}
