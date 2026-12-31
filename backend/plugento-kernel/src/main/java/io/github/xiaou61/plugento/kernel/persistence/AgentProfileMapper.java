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
public interface AgentProfileMapper {

    String COLUMNS = "id, workspace_id, name, icon, avatar_style_json, description, category, runtime_kind, system_prompt, "
            + "prompt_template_id, prompt_version_no, prompt_variables_json, model_profile_id, "
            + "skill_keys_json, plugin_keys_json, knowledge_base_keys_json, is_default, enabled, "
            + "published_version_no, canary_version_no, canary_percent, created_at, updated_at";

    @Select("SELECT COUNT(*) FROM agent_profiles WHERE workspace_id = #{workspaceId}")
    long countByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} "
            + "ORDER BY is_default DESC, id ASC LIMIT #{limit} OFFSET #{offset}")
    List<AgentProfileRow> listPageByWorkspace(@Param("workspaceId") long workspaceId,
            @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} AND enabled = TRUE "
            + "ORDER BY is_default DESC, id ASC")
    List<AgentProfileRow> listEnabledByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} "
            + "ORDER BY is_default DESC, id ASC")
    List<AgentProfileRow> listAllByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<AgentProfileRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} AND name = #{name} LIMIT 1")
    Optional<AgentProfileRow> findByName(@Param("workspaceId") long workspaceId, @Param("name") String name);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} AND enabled = TRUE "
            + "ORDER BY is_default DESC, id ASC LIMIT 1")
    Optional<AgentProfileRow> findDefaultByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM agent_profiles WHERE workspace_id = #{workspaceId} "
            + "AND prompt_template_id = #{templateId} ORDER BY id ASC")
    List<AgentProfileRow> listByPromptTemplate(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId);

    @Insert("""
            INSERT INTO agent_profiles (workspace_id, name, icon, avatar_style_json, description, category, runtime_kind, system_prompt,
                                        prompt_template_id, prompt_version_no, prompt_variables_json,
                                        model_profile_id, skill_keys_json, plugin_keys_json, knowledge_base_keys_json,
                                        is_default, enabled, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{icon}, #{avatarStyleJson}, #{description}, #{category}, #{runtimeKind}, #{systemPrompt},
                    #{promptTemplateId}, #{promptVersionNo}, #{promptVariablesJson},
                    #{modelProfileId}, #{skillKeysJson}, #{pluginKeysJson}, #{knowledgeBaseKeysJson},
                    #{isDefault}, #{enabled}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(AgentProfileRow row);

    @Update("""
            UPDATE agent_profiles SET name = #{name}, icon = #{icon}, avatar_style_json = #{avatarStyleJson}, description = #{description},
                   category = #{category}, runtime_kind = #{runtimeKind}, system_prompt = #{systemPrompt},
                   prompt_template_id = #{promptTemplateId}, prompt_version_no = #{promptVersionNo},
                   prompt_variables_json = #{promptVariablesJson}, model_profile_id = #{modelProfileId},
                   skill_keys_json = #{skillKeysJson}, plugin_keys_json = #{pluginKeysJson},
                   knowledge_base_keys_json = #{knowledgeBaseKeysJson},
                   is_default = #{isDefault}, enabled = #{enabled},
                   published_version_no = #{publishedVersionNo}, canary_version_no = #{canaryVersionNo},
                   canary_percent = #{canaryPercent}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(AgentProfileRow row);

    @Update("UPDATE agent_profiles SET is_default = FALSE WHERE workspace_id = #{workspaceId}")
    int clearDefault(@Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM agent_profiles WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
