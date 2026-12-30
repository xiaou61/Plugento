package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface AclEntryMapper {

    String COLUMNS = "id, workspace_id, resource_type, resource_id, subject_type, subject_id, permission, effect, "
            + "created_by, created_at, updated_at";

    @Insert(value = """
            INSERT INTO acl_entries (workspace_id, resource_type, resource_id, subject_type, subject_id, permission,
                                     effect, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{resourceType}, #{resourceId}, #{subjectType}, #{subjectId}, #{permission},
                    #{effect}, #{createdBy}, #{createdAt}, #{updatedAt})
            ON DUPLICATE KEY UPDATE effect = #{effect}, updated_at = #{updatedAt}
            """, databaseId = "mysql")
    @Insert(value = """
            INSERT INTO acl_entries (workspace_id, resource_type, resource_id, subject_type, subject_id, permission,
                                     effect, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{resourceType}, #{resourceId}, #{subjectType}, #{subjectId}, #{permission},
                    #{effect}, #{createdBy}, #{createdAt}, #{updatedAt})
            ON CONFLICT (resource_type, resource_id, subject_type, subject_id, permission)
            DO UPDATE SET effect = EXCLUDED.effect, updated_at = EXCLUDED.updated_at
            """, databaseId = "postgres")
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int upsert(AclEntryRow row);

    @Select("SELECT " + COLUMNS + " FROM acl_entries WHERE workspace_id = #{workspaceId} "
            + "AND resource_type = #{resourceType} AND resource_id = #{resourceId} ORDER BY id ASC")
    List<AclEntryRow> list(@Param("workspaceId") long workspaceId, @Param("resourceType") String resourceType,
            @Param("resourceId") long resourceId);

    @Select("SELECT " + COLUMNS + " FROM acl_entries WHERE workspace_id = #{workspaceId} "
            + "AND resource_type = #{resourceType} AND resource_id = #{resourceId} "
            + "AND subject_type = #{subjectType} AND subject_id = #{subjectId} AND permission = #{permission}")
    Optional<AclEntryRow> find(@Param("workspaceId") long workspaceId, @Param("resourceType") String resourceType,
            @Param("resourceId") long resourceId, @Param("subjectType") String subjectType,
            @Param("subjectId") String subjectId, @Param("permission") String permission);

    @Select("SELECT " + COLUMNS + " FROM acl_entries WHERE workspace_id = #{workspaceId} AND id = #{id} "
            + "AND resource_type = #{resourceType} AND resource_id = #{resourceId}")
    Optional<AclEntryRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("resourceType") String resourceType, @Param("resourceId") long resourceId);

    @Delete("DELETE FROM acl_entries WHERE id = #{id} AND workspace_id = #{workspaceId} "
            + "AND resource_type = #{resourceType} AND resource_id = #{resourceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("resourceType") String resourceType, @Param("resourceId") long resourceId);

    @Select("""
            <script>
            SELECT id, workspace_id, resource_type, resource_id, subject_type, subject_id, permission, effect,
                   created_by, created_at, updated_at
            FROM acl_entries WHERE workspace_id = #{workspaceId}
            <if test="resourceType != null">AND resource_type = #{resourceType}</if>
            <if test="resourceId != null">AND resource_id = #{resourceId}</if>
            <if test="subjectType != null">AND subject_type = #{subjectType}</if>
            <if test="subjectId != null">AND subject_id = #{subjectId}</if>
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<AclEntryRow> search(@Param("workspaceId") long workspaceId, @Param("resourceType") String resourceType,
            @Param("resourceId") Long resourceId, @Param("subjectType") String subjectType,
            @Param("subjectId") String subjectId, @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM acl_entries WHERE workspace_id = #{workspaceId}
            <if test="resourceType != null">AND resource_type = #{resourceType}</if>
            <if test="resourceId != null">AND resource_id = #{resourceId}</if>
            <if test="subjectType != null">AND subject_type = #{subjectType}</if>
            <if test="subjectId != null">AND subject_id = #{subjectId}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("resourceType") String resourceType,
            @Param("resourceId") Long resourceId, @Param("subjectType") String subjectType,
            @Param("subjectId") String subjectId);

    @Delete("DELETE FROM acl_entries WHERE workspace_id = #{workspaceId} AND subject_type = #{subjectType} "
            + "AND subject_id = #{subjectId}")
    int deleteBySubject(@Param("workspaceId") long workspaceId, @Param("subjectType") String subjectType,
            @Param("subjectId") String subjectId);

    @Select("SELECT role FROM memberships WHERE workspace_id = #{workspaceId} AND user_id = #{userId} LIMIT 1")
    String findUserRole(@Param("workspaceId") long workspaceId, @Param("userId") long userId);
}
