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
public interface CostBudgetMapper {

    String COLS = "id, workspace_id, scope, target_id, period, limit_amount, enabled, created_by, created_at, "
            + "updated_at";

    @Select("SELECT " + COLS + " FROM cost_budgets WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<CostBudgetRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM cost_budgets WHERE workspace_id = #{workspaceId} AND enabled = TRUE "
            + "ORDER BY id ASC")
    List<CostBudgetRow> listEnabled(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM cost_budgets WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<CostBudgetRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM cost_budgets WHERE workspace_id = #{workspaceId} "
            + "AND scope = #{scope} AND target_id = #{targetId} AND period = #{period}")
    Optional<CostBudgetRow> findByKey(@Param("workspaceId") long workspaceId, @Param("scope") String scope,
            @Param("targetId") long targetId, @Param("period") String period);

    @Insert("""
            INSERT INTO cost_budgets (workspace_id, scope, target_id, period, limit_amount, enabled, created_by,
                                      created_at, updated_at)
            VALUES (#{workspaceId}, #{scope}, #{targetId}, #{period}, #{limitAmount}, #{enabled}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(CostBudgetRow row);

    @Update("""
            UPDATE cost_budgets SET scope = #{scope}, target_id = #{targetId}, period = #{period},
                   limit_amount = #{limitAmount}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(CostBudgetRow row);

    @Delete("DELETE FROM cost_budgets WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
