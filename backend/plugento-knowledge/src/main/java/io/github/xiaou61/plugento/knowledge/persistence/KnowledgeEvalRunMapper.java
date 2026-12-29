package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeEvalRunMapper {

    String COLS = "id, workspace_id, set_id, mode, top_k, total, top1_accuracy, recall, mrr, detail_json, created_at";

    @Insert("""
            INSERT INTO knowledge_eval_runs (workspace_id, set_id, mode, top_k, total, top1_accuracy, recall, mrr,
                                             detail_json, created_at)
            VALUES (#{workspaceId}, #{setId}, #{mode}, #{topK}, #{total}, #{top1Accuracy}, #{recall}, #{mrr},
                    #{detailJson}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeEvalRunRow row);

    @Select("SELECT " + COLS + " FROM knowledge_eval_runs WHERE workspace_id = #{workspaceId} AND set_id = #{setId} "
            + "ORDER BY id DESC LIMIT 50")
    List<KnowledgeEvalRunRow> listBySet(@Param("workspaceId") long workspaceId, @Param("setId") long setId);
}
