package io.github.xiaou61.plugento.eval.persistence;

import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface EvalOnlineConfigMapper {

    String COLS = "workspace_id, enabled, sample_rate, rubric, updated_by, updated_at";

    @Select("SELECT " + COLS + " FROM eval_online_configs WHERE workspace_id = #{workspaceId}")
    Optional<EvalOnlineConfigRow> find(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO eval_online_configs (workspace_id, enabled, sample_rate, rubric, updated_by, updated_at)
            VALUES (#{workspaceId}, #{enabled}, #{sampleRate}, #{rubric}, #{updatedBy}, #{updatedAt})
            """)
    int insert(EvalOnlineConfigRow row);

    @Update("""
            UPDATE eval_online_configs SET enabled = #{enabled}, sample_rate = #{sampleRate}, rubric = #{rubric},
                   updated_by = #{updatedBy}, updated_at = #{updatedAt}
            WHERE workspace_id = #{workspaceId}
            """)
    int update(EvalOnlineConfigRow row);
}
