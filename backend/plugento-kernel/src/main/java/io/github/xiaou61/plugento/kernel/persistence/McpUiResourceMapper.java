package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface McpUiResourceMapper {

    String COLUMNS = "id, server_ref, resource_uri, name, mime_type, html, sha256, size_bytes, enabled, "
            + "fetched_at, updated_at";
    String META_COLUMNS = "id, server_ref, resource_uri, name, mime_type, sha256, size_bytes, enabled, "
            + "fetched_at, updated_at";

    @Insert("""
            INSERT INTO mcp_ui_resources (server_ref, resource_uri, name, mime_type, html, sha256, size_bytes,
                                          enabled, fetched_at, updated_at)
            VALUES (#{serverRef}, #{resourceUri}, #{name}, #{mimeType}, #{html}, #{sha256}, #{sizeBytes},
                    #{enabled}, #{fetchedAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(McpUiResourceRow row);

    @Update("""
            UPDATE mcp_ui_resources
               SET name = #{name}, mime_type = #{mimeType}, html = #{html}, sha256 = #{sha256},
                   size_bytes = #{sizeBytes}, fetched_at = #{fetchedAt}, updated_at = #{updatedAt}
             WHERE id = #{id}
            """)
    int updateContent(McpUiResourceRow row);

    @Update("UPDATE mcp_ui_resources SET enabled = #{enabled}, updated_at = #{updatedAt} WHERE id = #{id}")
    int updateEnabled(@Param("id") long id, @Param("enabled") boolean enabled,
            @Param("updatedAt") java.time.Instant updatedAt);

    @Select("SELECT " + COLUMNS + " FROM mcp_ui_resources WHERE id = #{id}")
    Optional<McpUiResourceRow> findById(@Param("id") long id);

    @Select("SELECT " + COLUMNS + " FROM mcp_ui_resources WHERE server_ref = #{serverRef} AND resource_uri = #{resourceUri}")
    Optional<McpUiResourceRow> findByRefAndUri(@Param("serverRef") String serverRef,
            @Param("resourceUri") String resourceUri);

    @Select("SELECT " + COLUMNS + " FROM mcp_ui_resources ORDER BY server_ref ASC, id ASC")
    List<McpUiResourceRow> listAll();

    @Select("SELECT " + META_COLUMNS + " FROM mcp_ui_resources WHERE server_ref = #{serverRef} ORDER BY id ASC")
    List<McpUiResourceRow> listByServer(@Param("serverRef") String serverRef);
}
