package io.github.xiaou61.plugento.knowledge.persistence;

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
public interface KnowledgeWikiPageMapper {

    String COLS = "id, workspace_id, kb_id, slug, title, content_md, source_refs_json, status, version_no, "
            + "created_by, updated_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM knowledge_wiki_pages WHERE workspace_id = #{workspaceId} "
            + "AND kb_id = #{kbId} ORDER BY (slug = 'index') DESC, id ASC")
    List<KnowledgeWikiPageRow> listByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);

    @Select("SELECT " + COLS + " FROM knowledge_wiki_pages WHERE workspace_id = #{workspaceId} "
            + "AND kb_id = #{kbId} AND slug = #{slug}")
    Optional<KnowledgeWikiPageRow> findBySlug(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId,
            @Param("slug") String slug);

    @Insert("""
            INSERT INTO knowledge_wiki_pages (workspace_id, kb_id, slug, title, content_md, source_refs_json,
                                              status, version_no, created_by, updated_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{kbId}, #{slug}, #{title}, #{contentMd}, #{sourceRefsJson},
                    #{status}, #{versionNo}, #{createdBy}, #{updatedBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(KnowledgeWikiPageRow row);

    @Update("""
            UPDATE knowledge_wiki_pages SET title = #{title}, content_md = #{contentMd},
                   source_refs_json = #{sourceRefsJson}, version_no = #{versionNo}, updated_by = #{updatedBy},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int updateContent(KnowledgeWikiPageRow row);

    @Delete("DELETE FROM knowledge_wiki_pages WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int deleteById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Delete("DELETE FROM knowledge_wiki_pages WHERE workspace_id = #{workspaceId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("workspaceId") long workspaceId, @Param("kbId") long kbId);
}
