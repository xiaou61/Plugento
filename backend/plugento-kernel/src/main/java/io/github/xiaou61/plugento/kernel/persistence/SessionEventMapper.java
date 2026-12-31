package io.github.xiaou61.plugento.kernel.persistence;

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
public interface SessionEventMapper {

    String COLUMNS = "id, session_id, run_id, seq, type, payload_json, created_at";

    @Insert("""
            INSERT INTO session_events (session_id, run_id, seq, type, payload_json, created_at)
            VALUES (#{sessionId}, #{runId}, #{seq}, #{type}, #{payloadJson}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SessionEventRow row);

    /** 批量插入（分支复制事件等场景），回填自增 id。 */
    @Insert("""
            <script>
            INSERT INTO session_events (session_id, run_id, seq, type, payload_json, created_at) VALUES
            <foreach collection="list" item="row" separator=",">
              (#{row.sessionId}, #{row.runId}, #{row.seq}, #{row.type}, #{row.payloadJson}, #{row.createdAt})
            </foreach>
            </script>
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertBatch(List<SessionEventRow> rows);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} ORDER BY id ASC")
    List<SessionEventRow> listBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} AND id > #{afterId} ORDER BY id ASC")
    List<SessionEventRow> listBySessionAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Select("SELECT COALESCE(MAX(id), 0) FROM session_events WHERE session_id = #{sessionId}")
    long maxIdBySession(@Param("sessionId") long sessionId);

    @Select("SELECT COALESCE(MAX(id), 0) FROM session_events WHERE session_id = #{sessionId} "
            + "AND type = 'CHAT_MESSAGE' AND id <= #{upToId}")
    long maxChatIdUpTo(@Param("sessionId") long sessionId, @Param("upToId") long upToId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} AND type = #{type} "
            + "ORDER BY id ASC")
    List<SessionEventRow> listBySessionAndType(@Param("sessionId") long sessionId, @Param("type") String type);

    @Select("SELECT COUNT(*) FROM session_events WHERE session_id = #{sessionId} AND type = 'CHAT_MESSAGE' "
            + "AND id > #{afterId} AND id <= #{upToId}")
    long countChatAfterUpTo(@Param("sessionId") long sessionId, @Param("afterId") long afterId,
            @Param("upToId") long upToId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} AND type = 'CHAT_MESSAGE' "
            + "AND id > #{afterId} AND id <= #{upToId} ORDER BY id DESC LIMIT #{limit}")
    List<SessionEventRow> listChatAfterUpToDesc(@Param("sessionId") long sessionId, @Param("afterId") long afterId,
            @Param("upToId") long upToId, @Param("limit") int limit);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE id = #{id} AND session_id = #{sessionId}")
    Optional<SessionEventRow> findByIdAndSession(@Param("id") long id, @Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE run_id = #{runId} AND type = #{type} ORDER BY id ASC LIMIT 1")
    Optional<SessionEventRow> findFirstByRunAndType(@Param("runId") long runId, @Param("type") String type);

    @Update("UPDATE session_events SET payload_json = #{payloadJson} WHERE id = #{id}")
    int updatePayload(@Param("id") long id, @Param("payloadJson") String payloadJson);

    @Update("UPDATE session_events SET payload_json = #{payloadJson} WHERE run_id = #{runId} AND type = #{type}")
    int updatePayloadByRun(@Param("runId") long runId, @Param("type") String type,
            @Param("payloadJson") String payloadJson);

    @Delete("DELETE FROM session_events WHERE id = #{id}")
    int deleteById(@Param("id") long id);

    @Delete("DELETE FROM session_events WHERE session_id = #{sessionId} AND id > #{afterId}")
    int deleteAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Delete("DELETE FROM session_events WHERE session_id = #{sessionId}")
    int deleteBySession(@Param("sessionId") long sessionId);

    /** 运行异常巡检（ADR-0089）：按 Run 取全部事件，按 id 升序保证顺序。 */
    @Select("SELECT " + COLUMNS + " FROM session_events WHERE run_id = #{runId} ORDER BY id ASC")
    List<SessionEventRow> listByRun(@Param("runId") long runId);
}
