package io.github.xiaou61.plugento.kernel.persistence;

import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface MessageMapper {

    @Insert("""
            INSERT INTO messages (session_id, role, content, run_id, created_at)
            VALUES (#{sessionId}, #{role}, #{content}, #{runId}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(MessageRow row);

    /** 批量插入（分支复制消息等场景），回填自增 id。 */
    @Insert("""
            <script>
            INSERT INTO messages (session_id, role, content, run_id, created_at) VALUES
            <foreach collection="list" item="row" separator=",">
              (#{row.sessionId}, #{row.role}, #{row.content}, #{row.runId}, #{row.createdAt})
            </foreach>
            </script>
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertBatch(List<MessageRow> rows);

    @Select("""
            SELECT id, session_id, role, content, run_id, created_at
            FROM messages WHERE session_id = #{sessionId} ORDER BY id ASC
            """)
    List<MessageRow> listBySession(@Param("sessionId") long sessionId);

    @Select("""
            SELECT id, session_id, role, content, run_id, created_at
            FROM messages WHERE session_id = #{sessionId} AND id > #{afterId} ORDER BY id ASC
            """)
    List<MessageRow> listBySessionAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Select("SELECT COALESCE(MAX(id), 0) FROM messages WHERE session_id = #{sessionId}")
    long maxIdBySession(@Param("sessionId") long sessionId);

    @Select("""
            SELECT id, session_id, role, content, run_id, created_at
            FROM messages WHERE run_id = #{runId} AND role = 'USER' ORDER BY id ASC LIMIT 1
            """)
    MessageRow findUserMessageByRun(@Param("runId") long runId);

    @Delete("DELETE FROM messages WHERE session_id = #{sessionId} AND id > #{afterId}")
    int deleteAfter(@Param("sessionId") long sessionId, @Param("afterId") long afterId);

    @Delete("DELETE FROM messages WHERE session_id = #{sessionId}")
    int deleteBySession(@Param("sessionId") long sessionId);

    @Select("""
            SELECT id, session_id, role, content, run_id, created_at
            FROM messages WHERE session_id = #{sessionId} AND role = 'USER' ORDER BY id DESC LIMIT 1
            """)
    MessageRow findLatestUserMessageBySession(@Param("sessionId") long sessionId);
}
