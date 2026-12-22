package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface SessionSummaryMapper {

    @Select("SELECT session_id, workspace_id, summary, covered_until_message_id, created_at, updated_at "
            + "FROM session_summaries WHERE session_id = #{sessionId}")
    Optional<SessionSummaryRow> find(@Param("sessionId") long sessionId);

    @Insert("""
            INSERT INTO session_summaries (session_id, workspace_id, summary, covered_until_message_id,
                                           created_at, updated_at)
            VALUES (#{sessionId}, #{workspaceId}, #{summary}, #{coveredUntilMessageId},
                    #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE summary = VALUES(summary),
                covered_until_message_id = VALUES(covered_until_message_id), updated_at = VALUES(updated_at)
            """)
    int upsert(SessionSummaryRow row);
}
