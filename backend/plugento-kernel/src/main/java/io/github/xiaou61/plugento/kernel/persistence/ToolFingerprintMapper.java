package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** agentic_tool_fingerprints 持久化（业务库，kernel 自有表，ADR-0103）。 */
@Mapper
public interface ToolFingerprintMapper {

    String COLS = "id, workspace_id, tool_name, extension_id, trusted_fingerprint, trusted_description, "
            + "trusted_schema, observed_fingerprint, observed_description, observed_schema, status, "
            + "detected_at, reviewed_by, reviewed_at, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM agentic_tool_fingerprints WHERE workspace_id = #{workspaceId} AND tool_name = #{toolName}")
    Optional<ToolFingerprintRow> find(@Param("workspaceId") long workspaceId, @Param("toolName") String toolName);

    @Select("SELECT " + COLS + " FROM agentic_tool_fingerprints WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<ToolFingerprintRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO agentic_tool_fingerprints (workspace_id, tool_name, extension_id, trusted_fingerprint,
                                                   trusted_description, trusted_schema, observed_fingerprint,
                                                   observed_description, observed_schema, status, detected_at,
                                                   created_at, updated_at)
            VALUES (#{workspaceId}, #{toolName}, #{extensionId}, #{trustedFingerprint}, #{trustedDescription},
                    #{trustedSchema}, #{observedFingerprint}, #{observedDescription}, #{observedSchema},
                    #{status}, #{detectedAt}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ToolFingerprintRow row);

    @Update("""
            UPDATE agentic_tool_fingerprints
            SET extension_id = #{extensionId}, observed_fingerprint = #{observedFingerprint},
                observed_description = #{observedDescription}, observed_schema = #{observedSchema},
                status = #{status}, detected_at = #{detectedAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateObserved(ToolFingerprintRow row);

    @Update("""
            UPDATE agentic_tool_fingerprints
            SET extension_id = #{extensionId}, trusted_fingerprint = #{observedFingerprint},
                trusted_description = #{observedDescription}, trusted_schema = #{observedSchema},
                observed_fingerprint = #{observedFingerprint}, observed_description = #{observedDescription},
                observed_schema = #{observedSchema}, status = #{status}, reviewed_by = #{reviewedBy},
                reviewed_at = #{reviewedAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateApproved(ToolFingerprintRow row);

    @Update("""
            UPDATE agentic_tool_fingerprints
            SET status = #{status}, reviewed_by = #{reviewedBy}, reviewed_at = #{reviewedAt}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateStatus(ToolFingerprintRow row);

    @Select("""
            <script>
            SELECT\s""" + COLS + """
            FROM agentic_tool_fingerprints
            WHERE workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            ORDER BY CASE status WHEN 'CHANGED' THEN 0 WHEN 'REJECTED' THEN 1 ELSE 2 END, updated_at DESC, id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<ToolFingerprintRow> list(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM agentic_tool_fingerprints
            WHERE workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("status") String status);
}
