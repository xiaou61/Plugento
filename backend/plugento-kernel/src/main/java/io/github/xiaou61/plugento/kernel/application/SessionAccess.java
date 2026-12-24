package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionMemberMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import org.springframework.stereotype.Component;

/**
 * 会话角色判定收口（ADR-0034）：Owner = sessions.user_id，其余取 session_members.role。
 * 非成员/不存在一律 404 不泄露存在性；已是成员但角色不足 403。
 */
@Component
public class SessionAccess {

    public record Access(SessionRow session, SessionRole role) {}

    private final SessionMapper sessionMapper;
    private final SessionMemberMapper sessionMemberMapper;

    public SessionAccess(SessionMapper sessionMapper, SessionMemberMapper sessionMemberMapper) {
        this.sessionMapper = sessionMapper;
        this.sessionMemberMapper = sessionMemberMapper;
    }

    /** 解析当前用户对会话的角色；无访问权返回 null。 */
    public SessionRole roleOf(SessionRow session, long userId) {
        if (session == null || session.id == null) {
            return null;
        }
        if (session.userId != null && session.userId == userId) {
            return SessionRole.OWNER;
        }
        String stored = sessionMemberMapper.findBySessionAndUser(session.id, userId)
                .map(row -> row.role)
                .orElse(null);
        return SessionRole.parse(stored);
    }

    /** 要求当前用户至少为 minRole；非成员抛 404「会话不存在」，角色不足抛 403。 */
    public Access require(long workspaceId, long userId, long sessionId, SessionRole minRole) {
        SessionRow session = sessionMapper.findById(sessionId)
                .filter(row -> row.workspaceId != null && row.workspaceId == workspaceId)
                .orElseThrow(() -> new NotFoundException("会话不存在"));
        SessionRole role = roleOf(session, userId);
        if (role == null) {
            throw new NotFoundException("会话不存在");
        }
        if (!role.atLeast(minRole)) {
            throw new AccessDeniedException("当前角色无权执行该操作");
        }
        return new Access(session, role);
    }

    /** 当前用户是会话成员（任意角色）时返回 true；不用于对外错误语义（调用方自行转 404 文案）。 */
    public boolean isMember(long workspaceId, long userId, long sessionId) {
        return sessionMapper.findById(sessionId)
                .filter(row -> row.workspaceId != null && row.workspaceId == workspaceId)
                .map(row -> roleOf(row, userId) != null)
                .orElse(false);
    }
}
