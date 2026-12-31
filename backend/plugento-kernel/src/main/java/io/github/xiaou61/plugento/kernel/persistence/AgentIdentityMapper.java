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
public interface AgentIdentityMapper {

    String COLS = "id, workspace_id, subject_type, subject_id, subject_name, kid, algorithm, public_key_jwk, "
            + "private_key_enc, status, created_at, rotated_at, retired_at, last_used_at";

    @Select("SELECT " + COLS + " FROM agent_identities WHERE workspace_id = #{workspaceId} "
            + "AND subject_type = #{subjectType} AND subject_id = #{subjectId} AND status = 'ACTIVE' "
            + "ORDER BY id ASC LIMIT 1")
    Optional<AgentIdentityRow> findActiveBySubject(@Param("workspaceId") long workspaceId,
            @Param("subjectType") String subjectType, @Param("subjectId") long subjectId);

    @Select("SELECT " + COLS + " FROM agent_identities WHERE workspace_id = #{workspaceId} "
            + "AND subject_type = #{subjectType} AND subject_name = #{subjectName} AND status = 'ACTIVE' "
            + "ORDER BY id ASC LIMIT 1")
    Optional<AgentIdentityRow> findActiveBySubjectName(@Param("workspaceId") long workspaceId,
            @Param("subjectType") String subjectType, @Param("subjectName") String subjectName);

    @Select("SELECT " + COLS + " FROM agent_identities WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgentIdentityRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM agent_identities WHERE kid = #{kid}")
    Optional<AgentIdentityRow> findByKid(@Param("kid") String kid);

    @Select("SELECT " + COLS + " FROM agent_identities WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<AgentIdentityRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    /** JWKS 发布：ACTIVE 全部 + 保留期内的 RETIRED（撤销的 REVOKED 永不发布）。 */
    @Select("SELECT " + COLS + " FROM agent_identities WHERE status = 'ACTIVE' "
            + "OR (status = 'RETIRED' AND retired_at IS NOT NULL AND retired_at >= #{cutoff}) ORDER BY id ASC")
    List<AgentIdentityRow> listPublished(@Param("cutoff") Instant cutoff);

    @Insert("""
            INSERT INTO agent_identities (workspace_id, subject_type, subject_id, subject_name, kid, algorithm,
                                          public_key_jwk, private_key_enc, status, created_at, rotated_at)
            VALUES (#{workspaceId}, #{subjectType}, #{subjectId}, #{subjectName}, #{kid}, #{algorithm},
                    #{publicKeyJwk}, #{privateKeyEnc}, #{status}, #{createdAt}, #{rotatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentIdentityRow row);

    @Update("""
            UPDATE agent_identities SET status = 'RETIRED', retired_at = #{now}, rotated_at = #{now}
            WHERE workspace_id = #{workspaceId} AND subject_type = #{subjectType} AND subject_id = #{subjectId}
              AND status = 'ACTIVE'
            """)
    int retireActiveBySubject(@Param("workspaceId") long workspaceId, @Param("subjectType") String subjectType,
            @Param("subjectId") long subjectId, @Param("now") Instant now);

    @Update("""
            UPDATE agent_identities SET status = 'RETIRED', retired_at = #{now}, rotated_at = #{now}
            WHERE workspace_id = #{workspaceId} AND subject_type = #{subjectType} AND subject_name = #{subjectName}
              AND status = 'ACTIVE'
            """)
    int retireActiveBySubjectName(@Param("workspaceId") long workspaceId, @Param("subjectType") String subjectType,
            @Param("subjectName") String subjectName, @Param("now") Instant now);

    @Update("""
            UPDATE agent_identities SET status = 'REVOKED', retired_at = #{now}
            WHERE id = #{id} AND workspace_id = #{workspaceId} AND status <> 'REVOKED'
            """)
    int revoke(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") Instant now);

    @Update("UPDATE agent_identities SET last_used_at = #{now} WHERE id = #{id}")
    int touchLastUsed(@Param("id") long id, @Param("now") Instant now);
}
