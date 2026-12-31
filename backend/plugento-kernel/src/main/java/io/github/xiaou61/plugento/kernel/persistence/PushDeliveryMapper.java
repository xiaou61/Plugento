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
public interface PushDeliveryMapper {

    String COLS = "id, workspace_id, source_type, source_id, channel_type, channel_key, target, content, status, "
            + "attempts, last_error, created_at, updated_at";

    @Insert("""
            INSERT INTO push_deliveries (workspace_id, source_type, source_id, channel_type, channel_key, target,
                                         content, status, attempts, last_error, created_at, updated_at)
            VALUES (#{workspaceId}, #{sourceType}, #{sourceId}, #{channelType}, #{channelKey}, #{target},
                    #{content}, #{status}, #{attempts}, #{lastError}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PushDeliveryRow row);

    @Select("""
            <script>
            SELECT id, workspace_id, source_type, source_id, channel_type, channel_key, target, content, status,
                   attempts, last_error, created_at, updated_at
            FROM push_deliveries WHERE workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="sourceType != null and sourceType != ''">AND source_type = #{sourceType}</if>
            <if test="sourceId != null">AND source_id = #{sourceId}</if>
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<PushDeliveryRow> list(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("sourceType") String sourceType, @Param("sourceId") Long sourceId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT " + COLS + " FROM push_deliveries WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<PushDeliveryRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("""
            <script>
            SELECT COUNT(*) FROM push_deliveries WHERE workspace_id = #{workspaceId}
            <if test="status != null and status != ''">AND status = #{status}</if>
            <if test="sourceType != null and sourceType != ''">AND source_type = #{sourceType}</if>
            <if test="sourceId != null">AND source_id = #{sourceId}</if>
            </script>
            """)
    long count(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("sourceType") String sourceType, @Param("sourceId") Long sourceId);

    @Update("""
            UPDATE push_deliveries SET status = #{status}, attempts = #{attempts}, last_error = #{lastError},
                   updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(PushDeliveryRow row);

    /** 任务中心（ADR-0091）：本工作区最近投递记录。 */
    @Select("SELECT " + COLS + " FROM push_deliveries WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC LIMIT #{limit}")
    List<PushDeliveryRow> listRecent(@Param("workspaceId") long workspaceId, @Param("limit") int limit);
}
