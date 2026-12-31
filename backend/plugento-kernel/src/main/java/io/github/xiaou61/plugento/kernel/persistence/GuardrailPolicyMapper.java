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
public interface GuardrailPolicyMapper {

    String COLS = "id, workspace_id, name, kind, pattern, action, scope, enabled, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM guardrail_policies WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<GuardrailPolicyRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM guardrail_policies WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<GuardrailPolicyRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO guardrail_policies (workspace_id, name, kind, pattern, action, scope, enabled, created_by,
                                            created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{kind}, #{pattern}, #{action}, #{scope}, #{enabled}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(GuardrailPolicyRow row);

    @Update("""
            UPDATE guardrail_policies SET name = #{name}, kind = #{kind}, pattern = #{pattern}, action = #{action},
                   scope = #{scope}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(GuardrailPolicyRow row);

    @Delete("DELETE FROM guardrail_policies WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
