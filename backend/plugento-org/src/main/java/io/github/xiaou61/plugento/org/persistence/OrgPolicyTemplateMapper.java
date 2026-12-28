package io.github.xiaou61.plugento.org.persistence;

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
public interface OrgPolicyTemplateMapper {

    String COLS = "id, workspace_id, name, description, settings_json, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM org_policy_templates WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<OrgPolicyTemplateRow> list(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM org_policy_templates WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<OrgPolicyTemplateRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO org_policy_templates (workspace_id, name, description, settings_json, created_by,
                                              created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{description}, #{settingsJson}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OrgPolicyTemplateRow row);

    @Update("""
            UPDATE org_policy_templates SET name = #{name}, description = #{description},
                   settings_json = #{settingsJson}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(OrgPolicyTemplateRow row);

    @Delete("DELETE FROM org_policy_templates WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
