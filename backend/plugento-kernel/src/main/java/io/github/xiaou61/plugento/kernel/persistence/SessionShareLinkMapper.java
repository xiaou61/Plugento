package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SessionShareLinkMapper {

    String COLUMNS = "id, workspace_id, session_id, token_hash, token_prefix, created_by, expires_at, revoked_at, "
            + "created_at";

    @Insert("""
            INSERT INTO session_share_links (workspace_id, session_id, token_hash, token_prefix, created_by,
                                             expires_at, created_at)
            VALUES (#{workspaceId}, #{sessionId}, #{tokenHash}, #{tokenPrefix}, #{createdBy}, #{expiresAt},
                    #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SessionShareLinkRow row);

    @Select("SELECT " + COLUMNS + " FROM session_share_links WHERE token_hash = #{tokenHash}")
    Optional<SessionShareLinkRow> findByTokenHash(@Param("tokenHash") String tokenHash);

    @Select("SELECT " + COLUMNS + " FROM session_share_links WHERE session_id = #{sessionId} "
            + "AND revoked_at IS NULL ORDER BY id DESC")
    List<SessionShareLinkRow> listActiveBySession(@Param("sessionId") long sessionId);

    @Update("UPDATE session_share_links SET revoked_at = #{now} "
            + "WHERE id = #{id} AND session_id = #{sessionId} AND revoked_at IS NULL")
    int revoke(@Param("id") long id, @Param("sessionId") long sessionId, @Param("now") Instant now);
}
