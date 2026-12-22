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

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} ORDER BY id ASC")
    List<SessionEventRow> listBySession(@Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE session_id = #{sessionId} AND id > #{afterId} ORDER BY id ASC")
    List<SessionEventRow> listBySessionAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE id = #{id} AND session_id = #{sessionId}")
    Optional<SessionEventRow> findByIdAndSession(@Param("id") long id, @Param("sessionId") long sessionId);

    @Select("SELECT " + COLUMNS + " FROM session_events WHERE run_id = #{runId} AND type = #{type} ORDER BY id ASC LIMIT 1")
    Optional<SessionEventRow> findFirstByRunAndType(@Param("runId") long runId, @Param("type") String type);

    @Update("UPDATE session_events SET payload_json = #{payloadJson} WHERE run_id = #{runId} AND type = #{type}")
    int updatePayloadByRun(@Param("runId") long runId, @Param("type") String type,
            @Param("payloadJson") String payloadJson);

    @Delete("DELETE FROM session_events WHERE id = #{id}")
    int deleteById(@Param("id") long id);

    @Delete("DELETE FROM session_events WHERE session_id = #{sessionId} AND id > #{afterId}")
    int deleteAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Delete("DELETE FROM session_events WHERE session_id = #{sessionId}")
    int deleteBySession(@Param("sessionId") long sessionId);
}
