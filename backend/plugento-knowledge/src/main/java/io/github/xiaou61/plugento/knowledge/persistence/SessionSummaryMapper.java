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

    @Insert(value = """
            INSERT INTO session_summaries (session_id, workspace_id, summary, covered_until_message_id,
                                           created_at, updated_at)
            VALUES (#{sessionId}, #{workspaceId}, #{summary}, #{coveredUntilMessageId},
                    #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE
                summary = IF(covered_until_message_id IS NULL
                        OR VALUES(covered_until_message_id) >= covered_until_message_id,
                        VALUES(summary), summary),
                updated_at = IF(covered_until_message_id IS NULL
                        OR VALUES(covered_until_message_id) >= covered_until_message_id,
                        VALUES(updated_at), updated_at),
                covered_until_message_id = IF(covered_until_message_id IS NULL
                        OR VALUES(covered_until_message_id) >= covered_until_message_id,
                        VALUES(covered_until_message_id), covered_until_message_id)
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO session_summaries (session_id, workspace_id, summary, covered_until_message_id,
                                           created_at, updated_at)
            VALUES (#{sessionId}, #{workspaceId}, #{summary}, #{coveredUntilMessageId},
                    #{createdAt}, #{updatedAt})
            ON CONFLICT (session_id) DO UPDATE SET
                summary = CASE WHEN session_summaries.covered_until_message_id IS NULL
                        OR EXCLUDED.covered_until_message_id >= session_summaries.covered_until_message_id
                        THEN EXCLUDED.summary ELSE session_summaries.summary END,
                updated_at = CASE WHEN session_summaries.covered_until_message_id IS NULL
                        OR EXCLUDED.covered_until_message_id >= session_summaries.covered_until_message_id
                        THEN EXCLUDED.updated_at ELSE session_summaries.updated_at END,
                covered_until_message_id = CASE WHEN session_summaries.covered_until_message_id IS NULL
                        OR EXCLUDED.covered_until_message_id >= session_summaries.covered_until_message_id
                        THEN EXCLUDED.covered_until_message_id ELSE session_summaries.covered_until_message_id END
            """, databaseId = "postgres")
    int upsert(SessionSummaryRow row);
}
