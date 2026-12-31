package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface FileMapper {

    @Insert("""
            INSERT INTO files (workspace_id, session_id, run_id, kind, name, mime_type, size,
                               sha256, storage_key, created_at)
            VALUES (#{workspaceId}, #{sessionId}, #{runId}, #{kind}, #{name}, #{mimeType}, #{size},
                    #{sha256}, #{storageKey}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(FileRow row);

    @Select("""
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    Optional<FileRow> findByIdAndWorkspace(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files WHERE id = #{id}
            """)
    Optional<FileRow> findById(@Param("id") long id);

    @Select("""
            <script>
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files
            WHERE workspace_id = #{workspaceId} AND id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY id ASC
            </script>
            """)
    List<FileRow> findByIdsAndWorkspace(@Param("workspaceId") long workspaceId, @Param("ids") List<Long> ids);

    @Update("""
            UPDATE files SET session_id = #{sessionId}, run_id = #{runId}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND run_id IS NULL
            """)
    int attachToRun(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("sessionId") long sessionId, @Param("runId") long runId);

    @Select("""
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files WHERE run_id = #{runId} AND workspace_id = #{workspaceId} AND kind = 'UPLOAD'
            ORDER BY id ASC
            """)
    List<FileRow> listUploadsByRun(@Param("runId") long runId, @Param("workspaceId") long workspaceId);

    @Select("""
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files WHERE workspace_id = #{workspaceId} AND session_id = #{sessionId} AND kind = 'ARTIFACT'
            ORDER BY id ASC
            """)
    List<FileRow> listArtifactsBySession(@Param("workspaceId") long workspaceId, @Param("sessionId") long sessionId);

    @Select("""
            SELECT id, workspace_id, session_id, run_id, kind, name, mime_type, size,
                   sha256, storage_key, created_at
            FROM files WHERE workspace_id = #{workspaceId} AND run_id = #{runId} AND kind = 'ARTIFACT'
            ORDER BY id ASC
            """)
    List<FileRow> listArtifactsByRun(@Param("runId") long runId, @Param("workspaceId") long workspaceId);

    /** 冲突策略 REPLACE：用分支产物内容覆盖主线同名产物登记（ADR-0055）。 */
    @Update("""
            UPDATE files SET run_id = #{runId}, size = #{size}, sha256 = #{sha256}, mime_type = #{mimeType},
                   storage_key = #{storageKey}
            WHERE id = #{id} AND kind = 'ARTIFACT'
            """)
    int updateArtifactContent(@Param("id") long id, @Param("runId") Long runId, @Param("size") Long size,
            @Param("sha256") String sha256, @Param("mimeType") String mimeType, @Param("storageKey") String storageKey);

    /** 重新生成时把上一轮 Run 的附件上传文件转到新 Run（产物文件保留在原 Run）。 */
    @Update("""
            UPDATE files SET run_id = #{newRunId}
            WHERE run_id = #{oldRunId} AND workspace_id = #{workspaceId} AND kind = 'UPLOAD'
            """)
    int reassignUploadsToRun(@Param("workspaceId") long workspaceId, @Param("oldRunId") long oldRunId,
            @Param("newRunId") long newRunId);
}
