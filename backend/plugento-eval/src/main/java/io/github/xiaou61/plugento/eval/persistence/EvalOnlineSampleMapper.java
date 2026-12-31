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
public interface EvalOnlineSampleMapper {

    String COLS = "id, workspace_id, run_id, session_id, agent_profile_id, status, verdict, reason, input_text, "
            + "output_text, prompt_tokens, completion_tokens, annotation_id, sampled_at, judged_at";

    @Insert("""
            INSERT INTO eval_online_samples (workspace_id, run_id, session_id, agent_profile_id, status,
                                             input_text, output_text, sampled_at)
            VALUES (#{workspaceId}, #{runId}, #{sessionId}, #{agentProfileId}, #{status},
                    #{inputText}, #{outputText}, #{sampledAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EvalOnlineSampleRow row);

    @Update("""
            UPDATE eval_online_samples SET status = #{status}, verdict = #{verdict}, reason = #{reason},
                   prompt_tokens = #{promptTokens}, completion_tokens = #{completionTokens},
                   annotation_id = #{annotationId}, judged_at = #{judgedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EvalOnlineSampleRow row);

    @Select("SELECT " + COLS + " FROM eval_online_samples WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<EvalOnlineSampleRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM eval_online_samples WHERE run_id = #{runId}")
    Optional<EvalOnlineSampleRow> findByRun(@Param("runId") long runId);

    @Select("<script>SELECT " + COLS + " FROM eval_online_samples WHERE workspace_id = #{workspaceId} "
            + "<if test=\"status != null and status != ''\">AND status = #{status}</if> "
            + "ORDER BY id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<EvalOnlineSampleRow> list(@Param("workspaceId") long workspaceId, @Param("status") String status,
            @Param("offset") long offset, @Param("limit") int limit);

    @Select("<script>SELECT COUNT(*) FROM eval_online_samples WHERE workspace_id = #{workspaceId} "
            + "<if test=\"status != null and status != ''\">AND status = #{status}</if></script>")
    long count(@Param("workspaceId") long workspaceId, @Param("status") String status);

    @Select("SELECT " + COLS + " FROM eval_online_samples WHERE workspace_id = #{workspaceId} "
            + "AND status = 'PENDING' ORDER BY id ASC LIMIT #{limit}")
    List<EvalOnlineSampleRow> listPending(@Param("workspaceId") long workspaceId, @Param("limit") int limit);

    @Delete("DELETE FROM eval_online_samples WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
