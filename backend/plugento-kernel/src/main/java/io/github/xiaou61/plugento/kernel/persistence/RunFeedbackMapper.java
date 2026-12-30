package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RunFeedbackMapper {

    String COLUMNS = "id, workspace_id, run_id, user_id, rating, created_at, updated_at";

    @Insert(value = """
            INSERT INTO run_feedback (workspace_id, run_id, user_id, rating, created_at, updated_at)
            VALUES (#{workspaceId}, #{runId}, #{userId}, #{rating}, #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE rating = #{rating}, updated_at = #{updatedAt}
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO run_feedback (workspace_id, run_id, user_id, rating, created_at, updated_at)
            VALUES (#{workspaceId}, #{runId}, #{userId}, #{rating}, #{createdAt}, #{updatedAt})
            ON CONFLICT (run_id, user_id) DO UPDATE SET rating = EXCLUDED.rating,
                updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    int upsert(RunFeedbackRow row);

    @Select("SELECT " + COLUMNS + " FROM run_feedback WHERE run_id = #{runId} AND user_id = #{userId}")
    Optional<RunFeedbackRow> findByRunAndUser(@Param("runId") long runId, @Param("userId") long userId);

    @Delete("DELETE FROM run_feedback WHERE run_id = #{runId} AND user_id = #{userId}")
    int deleteByRunAndUser(@Param("runId") long runId, @Param("userId") long userId);

    /** 当前用户在某会话下各 Run 的反馈（用于打开会话时回显点赞/点踩状态）。 */
    @Select("""
            SELECT f.id, f.workspace_id, f.run_id, f.user_id, f.rating, f.created_at, f.updated_at
            FROM run_feedback f JOIN runs r ON r.id = f.run_id
            WHERE r.session_id = #{sessionId} AND f.user_id = #{userId}
            ORDER BY f.run_id ASC
            """)
    List<RunFeedbackRow> listRatingsBySession(@Param("sessionId") long sessionId, @Param("userId") long userId);

    @Delete(value = """
            <script>
            DELETE f FROM run_feedback f JOIN runs r ON r.id = f.run_id
            WHERE r.session_id = #{sessionId} AND f.run_id IN
            <foreach collection="runIds" item="runId" open="(" separator="," close=")">#{runId}</foreach>
            </script>
            """, databaseId = "mysql")
    @Delete(value = """
            <script>
            DELETE FROM run_feedback WHERE id IN (
              SELECT f.id FROM run_feedback f JOIN runs r ON r.id = f.run_id
              WHERE r.session_id = #{sessionId} AND f.run_id IN
              <foreach collection="runIds" item="runId" open="(" separator="," close=")">#{runId}</foreach>)
            </script>
            """, databaseId = "postgres")
    int deleteByRunIds(@Param("sessionId") long sessionId, @Param("runIds") List<Long> runIds);

    @Delete(value = """
            DELETE f FROM run_feedback f JOIN runs r ON r.id = f.run_id
            WHERE r.session_id = #{sessionId}
            """, databaseId = "mysql")
    @Delete(value = """
            DELETE FROM run_feedback WHERE id IN (
              SELECT f.id FROM run_feedback f JOIN runs r ON r.id = f.run_id
              WHERE r.session_id = #{sessionId})
            """, databaseId = "postgres")
    int deleteBySession(@Param("sessionId") long sessionId);

    @Select("""
            SELECT COUNT(*) FROM run_feedback f
            JOIN runs r ON r.id = f.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId} AND f.rating = #{rating}
            """)
    long countByWorkspaceAndRating(@Param("workspaceId") long workspaceId, @Param("rating") String rating);

    /** 一次聚合返回工作区 UP/DOWN 反馈数（键 up/down），避免两次 COUNT 查询。 */
    @Select("""
            SELECT COALESCE(SUM(CASE WHEN f.rating = 'UP' THEN 1 ELSE 0 END), 0) AS up,
                   COALESCE(SUM(CASE WHEN f.rating = 'DOWN' THEN 1 ELSE 0 END), 0) AS down
            FROM run_feedback f
            JOIN runs r ON r.id = f.run_id
            JOIN sessions s ON s.id = r.session_id
            WHERE s.workspace_id = #{workspaceId}
            """)
    java.util.Map<String, Object> countSummaryByWorkspace(@Param("workspaceId") long workspaceId);
}
