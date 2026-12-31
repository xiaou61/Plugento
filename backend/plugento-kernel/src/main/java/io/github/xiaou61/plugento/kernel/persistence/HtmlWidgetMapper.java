package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface HtmlWidgetMapper {

    String COLUMNS = "id, workspace_id, session_id, run_id, name, version, html, created_by, created_at, "
            + "kind, source_ref, source_uri, payload_json";
    String META_COLUMNS = "id, workspace_id, session_id, run_id, name, version, created_by, created_at, "
            + "kind, source_ref, source_uri, payload_json";

    @Insert("""
            INSERT INTO html_widgets (workspace_id, session_id, run_id, name, version, html, created_by, created_at,
                                      kind, source_ref, source_uri, payload_json)
            VALUES (#{workspaceId}, #{sessionId}, #{runId}, #{name}, #{version}, #{html}, #{createdBy}, #{createdAt},
                    #{kind}, #{sourceRef}, #{sourceUri}, #{payloadJson})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(HtmlWidgetRow row);

    @Select("SELECT COALESCE(MAX(version), 0) FROM html_widgets WHERE session_id = #{sessionId} AND name = #{name}")
    int maxVersion(@Param("sessionId") long sessionId, @Param("name") String name);

    @Select("SELECT " + META_COLUMNS + " FROM html_widgets WHERE session_id = #{sessionId} ORDER BY id ASC")
    List<HtmlWidgetRow> listBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM html_widgets WHERE id = #{id}")
    Optional<HtmlWidgetRow> findById(@Param("id") long id);
}
