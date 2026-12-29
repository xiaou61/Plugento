package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeCitationMapper {

    @Insert("""
            INSERT INTO run_knowledge_citations (workspace_id, run_id, session_id, kb_id, document_id, chunk_id,
                                                 rank_no, score, document_name_snapshot, anchor_snapshot,
                                                 snippet_snapshot, kb_name_snapshot, source_url, chunk_hash,
                                                 document_checksum, created_at)
            VALUES (#{workspaceId}, #{runId}, #{sessionId}, #{kbId}, #{documentId}, #{chunkId},
                    #{rankNo}, #{score}, #{documentNameSnapshot}, #{anchorSnapshot},
                    #{snippetSnapshot}, #{kbNameSnapshot}, #{sourceUrl}, #{chunkHash},
                    #{documentChecksum}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeCitationRow row);

    @Select("""
            SELECT id, workspace_id, run_id, session_id, kb_id, document_id, chunk_id, rank_no, score,
                   document_name_snapshot, anchor_snapshot, snippet_snapshot, kb_name_snapshot, source_url,
                   chunk_hash, document_checksum, created_at
            FROM run_knowledge_citations WHERE workspace_id = #{workspaceId} AND run_id = #{runId}
            ORDER BY rank_no ASC
            """)
    List<KnowledgeCitationRow> listByRun(@Param("workspaceId") long workspaceId, @Param("runId") long runId);

    @Delete("DELETE FROM run_knowledge_citations WHERE workspace_id = #{workspaceId} AND run_id = #{runId}")
    int deleteByRun(@Param("workspaceId") long workspaceId, @Param("runId") long runId);

    @Select("SELECT COALESCE(MAX(rank_no), 0) FROM run_knowledge_citations WHERE workspace_id = #{workspaceId} AND run_id = #{runId}")
    int maxRank(@Param("workspaceId") long workspaceId, @Param("runId") long runId);
}
