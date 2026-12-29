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
public interface PromptTemplateMapper {

    String COLUMNS = "id, workspace_id, template_key, name, description, category, tags_json, content, "
            + "variables_json, current_version, published_version, created_by, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM prompt_templates WHERE workspace_id = #{workspaceId} "
            + "ORDER BY updated_at DESC, id DESC")
    List<PromptTemplateRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM prompt_templates WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<PromptTemplateRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLUMNS + " FROM prompt_templates WHERE workspace_id = #{workspaceId} "
            + "AND template_key = #{templateKey}")
    Optional<PromptTemplateRow> findByKey(@Param("workspaceId") long workspaceId,
            @Param("templateKey") String templateKey);

    @Insert("""
            INSERT INTO prompt_templates (workspace_id, template_key, name, description, category, tags_json, content,
                                          variables_json, current_version, published_version, created_by, created_at,
                                          updated_at)
            VALUES (#{workspaceId}, #{templateKey}, #{name}, #{description}, #{category}, #{tagsJson}, #{content},
                    #{variablesJson}, #{currentVersion}, #{publishedVersion}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PromptTemplateRow row);

    @Update("""
            UPDATE prompt_templates SET name = #{name}, description = #{description}, category = #{category},
                   tags_json = #{tagsJson}, content = #{content}, variables_json = #{variablesJson},
                   current_version = #{currentVersion}, published_version = #{publishedVersion},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(PromptTemplateRow row);

    @Update("UPDATE prompt_templates SET published_version = #{publishedVersion}, updated_at = #{updatedAt} "
            + "WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int updatePublished(@Param("id") long id, @Param("workspaceId") long workspaceId,
            @Param("publishedVersion") Integer publishedVersion, @Param("updatedAt") java.time.Instant updatedAt);

    @Delete("DELETE FROM prompt_templates WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
