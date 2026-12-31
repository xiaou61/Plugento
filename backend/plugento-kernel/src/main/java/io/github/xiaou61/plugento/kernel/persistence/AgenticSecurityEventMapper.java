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

/** agentic_security_events 持久化（业务库，kernel 自有表，ADR-0103）。 */
@Mapper
public interface AgenticSecurityEventMapper {

    String COLS = "id, workspace_id, event_type, asi, severity, title, detail_json, run_id, session_id, "
            + "agent_profile_id, status, acked_by, acked_at, created_at";

    @Insert("""
            INSERT INTO agentic_security_events (workspace_id, event_type, asi, severity, title, detail_json,
                                                 run_id, session_id, agent_profile_id, status, created_at)
            VALUES (#{workspaceId}, #{eventType}, #{asi}, #{severity}, #{title}, #{detailJson},
                    #{runId}, #{sessionId}, #{agentProfileId}, 'OPEN', #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgenticSecurityEventRow row);

    @Select("SELECT " + COLS + " FROM agentic_security_events WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgenticSecurityEventRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Update("""
            UPDATE agentic_security_events SET status = #{status}, acked_by = #{ackedBy}, acked_at = #{ackedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateStatus(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("status") String status, @Param("ackedBy") long ackedBy, @Param("ackedAt") Instant ackedAt);

    @Select("""
            <script>
            SELECT\s""" + COLS + """
            FROM agentic_security_events
            WHERE workspace_id = #{workspaceId}
            <if test="asi != null and asi != ''">AND asi = #{asi}</if>
            <if test="eventType != null and eventType != ''">AND event_type = #{eventType}</if>
            <if test="severity != null and severity != ''">AND severity = #{severity}</if>
            <if test="status != null and status != ''">AND status = #{status}</if>
            ORDER BY created_at DESC, id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AgenticSecurityEventRow> list(@Param("workspaceId") long workspaceId, @Param("asi") String asi,
            @Param("eventType") String eventType, @Param("severity") String severity,
            @Param("status") String status, @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM agentic_security_events
            WHERE workspace_id = #{workspaceId}
            <if test="asi != null and asi != ''">AND asi = #{asi}</if>
            <if test="eventType != null and eventType != ''">AND event_type = #{eventType}</if>
            <if test="severity != null and severity != ''">AND severity = #{severity}</if>
            <if test="status != null and status != ''">AND status = #{status}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("asi") String asi,
            @Param("eventType") String eventType, @Param("severity") String severity,
            @Param("status") String status);

    @Select("""
            SELECT asi, COUNT(*) AS total,
                   SUM(CASE WHEN status = 'OPEN' THEN 1 ELSE 0 END) AS open_count
            FROM agentic_security_events
            WHERE workspace_id = #{workspaceId}
            GROUP BY asi
            """)
    List<AsiCountRow> countByAsi(@Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM agentic_security_events WHERE workspace_id = #{workspaceId}")
    long countAll(@Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM agentic_security_events WHERE workspace_id = #{workspaceId} AND status = 'OPEN'")
    long countOpen(@Param("workspaceId") long workspaceId);

    class AsiCountRow {
        public String asi;
        public Long total;
        public Long openCount;
    }
}
