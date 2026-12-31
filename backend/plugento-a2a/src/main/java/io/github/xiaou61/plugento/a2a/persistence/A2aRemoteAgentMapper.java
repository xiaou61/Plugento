package io.github.xiaou61.plugento.a2a.persistence;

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
public interface A2aRemoteAgentMapper {

    String COLUMNS = "id, workspace_id, name, description, agent_card_url, endpoint_url, protocol_binding, "
            + "protocol_version, tenant, trust_level, auth_type, auth_header_name, auth_secret_enc, card_json, "
            + "card_signed, signature_verified, enabled, last_error, last_checked_at, created_by, created_at, updated_at";

    @Insert("""
            INSERT INTO a2a_remote_agents (workspace_id, name, description, agent_card_url, endpoint_url,
                                           protocol_binding, protocol_version, tenant, trust_level, auth_type,
                                           auth_header_name, auth_secret_enc, card_json, card_signed,
                                           signature_verified, enabled, last_error, last_checked_at, created_by,
                                           created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{description}, #{agentCardUrl}, #{endpointUrl},
                    #{protocolBinding}, #{protocolVersion}, #{tenant}, #{trustLevel}, #{authType},
                    #{authHeaderName}, #{authSecretEnc}, #{cardJson}, #{cardSigned},
                    #{signatureVerified}, #{enabled}, #{lastError}, #{lastCheckedAt}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(A2aRemoteAgentRow row);

    @Update("""
            UPDATE a2a_remote_agents SET name = #{name}, description = #{description},
                   agent_card_url = #{agentCardUrl}, endpoint_url = #{endpointUrl},
                   protocol_binding = #{protocolBinding}, protocol_version = #{protocolVersion},
                   tenant = #{tenant}, trust_level = #{trustLevel}, auth_type = #{authType},
                   auth_header_name = #{authHeaderName}, auth_secret_enc = #{authSecretEnc},
                   card_json = #{cardJson}, card_signed = #{cardSigned}, signature_verified = #{signatureVerified},
                   enabled = #{enabled}, last_error = #{lastError}, last_checked_at = #{lastCheckedAt},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(A2aRemoteAgentRow row);

    @Select("SELECT " + COLUMNS + " FROM a2a_remote_agents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<A2aRemoteAgentRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM a2a_remote_agents WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC")
    List<A2aRemoteAgentRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM a2a_remote_agents WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
