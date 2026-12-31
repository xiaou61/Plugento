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

/** background_jobs 持久化（ADR-0091）：幂等入队、到期认领、成功/失败退避与手动重试重置。 */
@Mapper
public interface BackgroundJobMapper {

    String COLS = "id, workspace_id, job_type, name, idempotency_key, payload_json, status, attempts, max_attempts, "
            + "last_error, next_retry_at, started_at, finished_at, created_at, updated_at";

    @Insert("""
            INSERT INTO background_jobs (workspace_id, job_type, name, idempotency_key, payload_json, status,
                                         attempts, max_attempts, next_retry_at, created_at, updated_at)
            VALUES (#{workspaceId}, #{jobType}, #{name}, #{idempotencyKey}, #{payloadJson}, #{status},
                    #{attempts}, #{maxAttempts}, #{nextRetryAt}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(BackgroundJobRow row);

    @Select("SELECT " + COLS + " FROM background_jobs WHERE workspace_id = #{workspaceId} "
            + "AND idempotency_key = #{idempotencyKey}")
    Optional<BackgroundJobRow> findByIdempotencyKey(@Param("workspaceId") long workspaceId,
            @Param("idempotencyKey") String idempotencyKey);

    @Select("SELECT " + COLS + " FROM background_jobs WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<BackgroundJobRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("<script>SELECT " + COLS + " FROM background_jobs WHERE workspace_id = #{workspaceId} "
            + "<if test=\"status != null and status != ''\">AND status = #{status}</if> "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<BackgroundJobRow> listByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("status") String status, @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT " + COLS + " FROM background_jobs WHERE status = 'PENDING' "
            + "AND (next_retry_at IS NULL OR next_retry_at <= #{now}) ORDER BY id ASC LIMIT #{limit}")
    List<BackgroundJobRow> listDue(@Param("now") Instant now, @Param("limit") int limit);

    @Update("""
            UPDATE background_jobs SET status = 'RUNNING', attempts = attempts + 1,
                   started_at = #{now}, updated_at = #{now}, last_error = NULL
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int claim(@Param("id") long id, @Param("now") Instant now);

    @Update("""
            UPDATE background_jobs SET status = 'SUCCEEDED', finished_at = #{now}, updated_at = #{now},
                   last_error = NULL, next_retry_at = NULL
            WHERE id = #{id}
            """)
    int finishSuccess(@Param("id") long id, @Param("now") Instant now);

    @Update("""
            UPDATE background_jobs SET status = #{status}, last_error = #{lastError},
                   next_retry_at = #{nextRetryAt}, finished_at = #{finishedAt}, updated_at = #{now}
            WHERE id = #{id}
            """)
    int finishFailure(@Param("id") long id, @Param("status") String status, @Param("lastError") String lastError,
            @Param("nextRetryAt") Instant nextRetryAt, @Param("finishedAt") Instant finishedAt,
            @Param("now") Instant now);

    @Update("""
            UPDATE background_jobs SET status = 'PENDING', attempts = 0, last_error = NULL,
                   next_retry_at = #{now}, started_at = NULL, finished_at = NULL, updated_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status IN ('FAILED', 'DEAD')
            """)
    int resetForRetry(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);
}
