package io.github.xiaou61.plugento.eval.persistence;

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
public interface EvalDatasetMapper {

    String COLS = "id, workspace_id, name, description, agent_profile_id, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM eval_datasets WHERE workspace_id = #{workspaceId} "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}")
    List<EvalDatasetRow> list(@Param("workspaceId") long workspaceId, @Param("offset") long offset,
            @Param("limit") int limit);

    @Select("SELECT " + COLS + " FROM eval_datasets WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<EvalDatasetRow> listAll(@Param("workspaceId") long workspaceId);

    @Select("SELECT COUNT(*) FROM eval_datasets WHERE workspace_id = #{workspaceId}")
    long count(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM eval_datasets WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<EvalDatasetRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO eval_datasets (workspace_id, name, description, agent_profile_id, created_by,
                                       created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{description}, #{agentProfileId}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalDatasetRow row);

    @Update("""
            UPDATE eval_datasets SET name = #{name}, description = #{description},
                   agent_profile_id = #{agentProfileId}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EvalDatasetRow row);

    @Delete("DELETE FROM eval_datasets WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
