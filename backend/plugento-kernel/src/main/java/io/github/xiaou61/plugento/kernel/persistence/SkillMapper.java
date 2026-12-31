package io.github.xiaou61.plugento.kernel.persistence;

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
public interface SkillMapper {

    String COLUMNS = "id, workspace_id, extension_id, skill_key, name, description, prompt_md, enabled, created_at, "
            + "source, trust_level, license, compatibility, metadata_json, allowed_tools, content_hash";

    @Select("SELECT COUNT(*) FROM skills WHERE workspace_id = #{workspaceId}")
    long countByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + """
            FROM skills WHERE workspace_id = #{workspaceId}
            ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}
            """)
    List<SkillRow> listPageByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT " + COLUMNS + " FROM skills WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<SkillRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM skills WHERE workspace_id = #{workspaceId} AND enabled = TRUE ORDER BY id ASC")
    List<SkillRow> listEnabledByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM skills WHERE workspace_id = #{workspaceId} AND skill_key = #{skillKey} LIMIT 1")
    Optional<SkillRow> findByKey(@Param("workspaceId") long workspaceId, @Param("skillKey") String skillKey);

    @Select("SELECT " + COLUMNS + " FROM skills WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<SkillRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO skills (workspace_id, extension_id, skill_key, name, description, prompt_md, enabled, created_at,
                                source, trust_level, license, compatibility, metadata_json, allowed_tools, content_hash)
            VALUES (#{workspaceId}, #{extensionId}, #{skillKey}, #{name}, #{description}, #{promptMd}, #{enabled}, #{createdAt},
                    #{source}, #{trustLevel}, #{license}, #{compatibility}, #{metadataJson}, #{allowedTools}, #{contentHash})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SkillRow row);

    @Update("""
            UPDATE skills SET skill_key = #{skillKey}, name = #{name}, description = #{description},
                              prompt_md = #{promptMd}, enabled = #{enabled},
                              license = #{license}, compatibility = #{compatibility}, metadata_json = #{metadataJson},
                              allowed_tools = #{allowedTools}, content_hash = #{contentHash}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(SkillRow row);

    @Delete("DELETE FROM skills WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
