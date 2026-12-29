package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface PromptTemplateVersionMapper {

    String COLUMNS = "id, workspace_id, template_id, version_no, content, variables_json, change_note, "
            + "created_by, created_at";

    @Select("SELECT " + COLUMNS + " FROM prompt_template_versions WHERE workspace_id = #{workspaceId} "
            + "AND template_id = #{templateId} ORDER BY version_no DESC")
    List<PromptTemplateVersionRow> listByTemplate(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId);

    @Select("SELECT " + COLUMNS + " FROM prompt_template_versions WHERE workspace_id = #{workspaceId} "
            + "AND template_id = #{templateId} AND version_no = #{versionNo}")
    Optional<PromptTemplateVersionRow> findByVersion(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId, @Param("versionNo") int versionNo);

    @Select("SELECT " + COLUMNS + " FROM prompt_template_versions WHERE workspace_id = #{workspaceId} "
            + "AND template_id = #{templateId} ORDER BY version_no DESC LIMIT 1")
    Optional<PromptTemplateVersionRow> findLatest(@Param("workspaceId") long workspaceId,
            @Param("templateId") long templateId);

    @Insert("""
            INSERT INTO prompt_template_versions (workspace_id, template_id, version_no, content, variables_json,
                                                  change_note, created_by, created_at)
            VALUES (#{workspaceId}, #{templateId}, #{versionNo}, #{content}, #{variablesJson}, #{changeNote},
                    #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PromptTemplateVersionRow row);
}
