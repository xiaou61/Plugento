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
public interface McpUiContextMapper {

    String COLUMNS = "id, widget_id, session_id, workspace_id, server_ref, resource_uri, context_json, "
            + "created_at, updated_at";

    @Insert("""
            INSERT INTO mcp_ui_contexts (widget_id, session_id, workspace_id, server_ref, resource_uri,
                                         context_json, created_at, updated_at)
            VALUES (#{widgetId}, #{sessionId}, #{workspaceId}, #{serverRef}, #{resourceUri},
                    #{contextJson}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(McpUiContextRow row);

    @Update("""
            UPDATE mcp_ui_contexts
               SET context_json = #{contextJson}, server_ref = #{serverRef}, resource_uri = #{resourceUri},
                   updated_at = #{updatedAt}
             WHERE widget_id = #{widgetId}
            """)
    int updateByWidget(McpUiContextRow row);

    @Select("SELECT " + COLUMNS + " FROM mcp_ui_contexts WHERE widget_id = #{widgetId}")
    Optional<McpUiContextRow> findByWidgetId(@Param("widgetId") long widgetId);

    @Select("SELECT " + COLUMNS + " FROM mcp_ui_contexts WHERE session_id = #{sessionId} ORDER BY updated_at DESC, id DESC")
    List<McpUiContextRow> listBySession(@Param("sessionId") long sessionId);
}
