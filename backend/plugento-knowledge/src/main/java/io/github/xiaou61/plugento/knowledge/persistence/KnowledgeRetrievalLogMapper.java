package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeRetrievalLogMapper {

    @Insert("""
            INSERT INTO knowledge_retrieval_logs (workspace_id, kb_ids_json, source, run_id, session_id, query, mode,
                                                  candidates, judged, hits, top_score, rounds, latency_ms, no_hit,
                                                  created_at)
            VALUES (#{workspaceId}, #{kbIdsJson}, #{source}, #{runId}, #{sessionId}, #{query}, #{mode},
                    #{candidates}, #{judged}, #{hits}, #{topScore}, #{rounds}, #{latencyMs}, #{noHit},
                    #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeRetrievalLogRow row);

    /** 知识缺口：近 N 天无命中问题按问题聚合（评测 / 调试不算缺口）。 */
    @Select(value = """
            SELECT query AS query, COUNT(*) AS hitCount, COALESCE(MAX(top_score), 0) AS maxTopScore,
                   MAX(created_at) AS lastSeenAt
            FROM knowledge_retrieval_logs
            WHERE workspace_id = #{workspaceId}
              AND no_hit = 1
              AND source NOT IN ('EVAL', 'TEST')
              AND created_at >= #{since}
              AND JSON_OVERLAPS(kb_ids_json, JSON_ARRAY(#{kbId}))
            GROUP BY query
            ORDER BY hitCount DESC, lastSeenAt DESC
            LIMIT #{limit}
            """, databaseId = "mysql")
    @Select(value = """
            SELECT query AS query, COUNT(*) AS hitCount, COALESCE(MAX(top_score), 0) AS maxTopScore,
                   MAX(created_at) AS lastSeenAt
            FROM knowledge_retrieval_logs
            WHERE workspace_id = #{workspaceId}
              AND no_hit = 1
              AND source NOT IN ('EVAL', 'TEST')
              AND created_at >= #{since}
              AND CAST(kb_ids_json AS JSONB) @> jsonb_build_array(CAST(#{kbId} AS BIGINT))
            GROUP BY query
            ORDER BY hitCount DESC, lastSeenAt DESC
            LIMIT #{limit}
            """, databaseId = "postgres")
    List<GapRow> listGaps(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("since") Instant since, @Param("limit") int limit);

    @Delete("DELETE FROM knowledge_retrieval_logs WHERE created_at < #{before}")
    int deleteBefore(@Param("before") Instant before);

    class GapRow {
        public String query;
        public Long hitCount;
        public Double maxTopScore;
        public Instant lastSeenAt;
    }
}
