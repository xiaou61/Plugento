package io.github.xiaou61.plugento.knowledge.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface KnowledgeWikiRevisionMapper {

    String COLS = "id, workspace_id, kb_id, page_id, version_no, title, content_md, source_refs_json, "
            + "created_by, created_at";

    @Insert("""
            INSERT INTO knowledge_wiki_page_revisions (workspace_id, kb_id, page_id, version_no, title,
                                                       content_md, source_refs_json, created_by, created_at)
            VALUES (#{workspaceId}, #{kbId}, #{pageId}, #{versionNo}, #{title},
                    #{contentMd}, #{sourceRefsJson}, #{createdBy}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeWikiRevisionRow row);

    @Select("SELECT " + COLS + " FROM knowledge_wiki_page_revisions WHERE workspace_id = #{workspaceId} "
            + "AND page_id = #{pageId} ORDER BY version_no DESC")
    List<KnowledgeWikiRevisionRow> listByPage(@Param("workspaceId") long workspaceId, @Param("pageId") long pageId);

    @Select("SELECT " + COLS + " FROM knowledge_wiki_page_revisions WHERE workspace_id = #{workspaceId} "
            + "AND page_id = #{pageId} AND version_no = #{versionNo}")
    Optional<KnowledgeWikiRevisionRow> find(@Param("workspaceId") long workspaceId, @Param("pageId") long pageId,
            @Param("versionNo") int versionNo);

    @Delete("DELETE FROM knowledge_wiki_page_revisions WHERE workspace_id = #{workspaceId} AND page_id = #{pageId}")
    int deleteByPage(@Param("workspaceId") long workspaceId, @Param("pageId") long pageId);

    @Delete("DELETE FROM knowledge_wiki_page_revisions WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);
}
