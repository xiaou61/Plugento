package io.github.xiaou61.plugento.web.persistence;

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
public interface EmbedAppMapper {

    String COLS = "id, workspace_id, name, public_key, agent_profile_id, title, allowed_origins_json, enabled, "
            + "created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM embed_apps WHERE public_key = #{publicKey}")
    Optional<EmbedAppRow> findByPublicKey(@Param("publicKey") String publicKey);

    @Select("SELECT " + COLS + " FROM embed_apps WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<EmbedAppRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM embed_apps WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<EmbedAppRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO embed_apps (workspace_id, name, public_key, agent_profile_id, title, allowed_origins_json,
                                    enabled, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{publicKey}, #{agentProfileId}, #{title}, #{allowedOriginsJson},
                    #{enabled}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EmbedAppRow row);

    @Update("""
            UPDATE embed_apps SET name = #{name}, agent_profile_id = #{agentProfileId}, title = #{title},
                   allowed_origins_json = #{allowedOriginsJson}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EmbedAppRow row);

    @Delete("DELETE FROM embed_apps WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
