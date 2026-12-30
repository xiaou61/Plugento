package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;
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
public interface EmbedConversationMapper {

    String COLS = "id, embed_app_id, workspace_id, visitor_id, session_id, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM embed_conversations WHERE embed_app_id = #{embedAppId} "
            + "AND visitor_id = #{visitorId}")
    Optional<EmbedConversationRow> findByVisitor(@Param("embedAppId") long embedAppId,
            @Param("visitorId") String visitorId);

    @Select("SELECT " + COLS + " FROM embed_conversations WHERE embed_app_id = #{embedAppId}")
    List<EmbedConversationRow> listByEmbedApp(@Param("embedAppId") long embedAppId);

    @Insert("""
            INSERT INTO embed_conversations (embed_app_id, workspace_id, visitor_id, session_id, created_at, updated_at)
            VALUES (#{embedAppId}, #{workspaceId}, #{visitorId}, #{sessionId}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EmbedConversationRow row);

    @Update("UPDATE embed_conversations SET session_id = #{sessionId}, updated_at = #{updatedAt} WHERE id = #{id}")
    int updateSession(@Param("id") long id, @Param("sessionId") long sessionId,
            @Param("updatedAt") Instant updatedAt);

    @Delete("DELETE FROM embed_conversations WHERE embed_app_id = #{embedAppId}")
    int deleteByEmbedApp(@Param("embedAppId") long embedAppId);
}
