package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface NotificationMapper {

    String COLUMNS = "id, workspace_id, user_id, type, title, content, session_id, event_id, actor_id, read_at, "
            + "created_at";

    @Insert("""
            INSERT INTO notifications (workspace_id, user_id, type, title, content, session_id, event_id, actor_id,
                                       created_at)
            VALUES (#{workspaceId}, #{userId}, #{type}, #{title}, #{content}, #{sessionId}, #{eventId}, #{actorId},
                    #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NotificationRow row);

    @Select("SELECT " + COLUMNS + " FROM notifications WHERE id = #{id} AND user_id = #{userId}")
    Optional<NotificationRow> findByIdAndUser(@Param("id") long id, @Param("userId") long userId);

    @Select("SELECT " + COLUMNS + " FROM notifications WHERE user_id = #{userId} ORDER BY id DESC "
            + "LIMIT #{limit} OFFSET #{offset}")
    List<NotificationRow> listByUser(@Param("userId") long userId, @Param("limit") int limit,
            @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM notifications WHERE user_id = #{userId}")
    long countByUser(@Param("userId") long userId);

    @Select("SELECT COUNT(*) FROM notifications WHERE user_id = #{userId} AND read_at IS NULL")
    long countUnread(@Param("userId") long userId);

    @Update("UPDATE notifications SET read_at = #{now} WHERE id = #{id} AND user_id = #{userId} AND read_at IS NULL")
    int markRead(@Param("id") long id, @Param("userId") long userId, @Param("now") Instant now);

    @Update("UPDATE notifications SET read_at = #{now} WHERE user_id = #{userId} AND read_at IS NULL")
    int markAllRead(@Param("userId") long userId, @Param("now") Instant now);
}
