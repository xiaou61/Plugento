package io.github.xiaou61.plugento.channel.im.persistence;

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
public interface ImConfirmationMapper {

    String COLS = "id, task_id, channel_id, workspace_id, user_id, external_user_id, conversation_id, session_id, "
            + "run_id, step_id, tool_name, arguments_preview, status, expires_at, decided_at, created_at";

    @Insert("""
            INSERT INTO im_confirmations (task_id, channel_id, workspace_id, user_id, external_user_id,
                                          conversation_id, session_id, run_id, step_id, tool_name,
                                          arguments_preview, status, expires_at, created_at)
            VALUES (#{taskId}, #{channelId}, #{workspaceId}, #{userId}, #{externalUserId},
                    #{conversationId}, #{sessionId}, #{runId}, #{stepId}, #{toolName},
                    #{argumentsPreview}, #{status}, #{expiresAt}, #{createdAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ImConfirmationRow row);

    @Select("SELECT " + COLS + " FROM im_confirmations "
            + "WHERE channel_id = #{channelId} AND external_user_id = #{externalUserId} AND status = 'PENDING' "
            + "ORDER BY id DESC LIMIT 1")
    Optional<ImConfirmationRow> findLatestPending(@Param("channelId") long channelId,
            @Param("externalUserId") String externalUserId);

    @Select("SELECT " + COLS + " FROM im_confirmations WHERE task_id = #{taskId}")
    Optional<ImConfirmationRow> findByTaskId(@Param("taskId") String taskId);

    @Select("SELECT " + COLS + " FROM im_confirmations "
            + "WHERE channel_id = #{channelId} AND conversation_id = #{conversationId} AND status = 'PENDING' "
            + "ORDER BY id DESC LIMIT 1")
    Optional<ImConfirmationRow> findLatestPendingByConversation(@Param("channelId") long channelId,
            @Param("conversationId") String conversationId);

    @Update("UPDATE im_confirmations SET status = #{status}, decided_at = #{decidedAt} "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int decide(@Param("id") long id, @Param("status") String status, @Param("decidedAt") Instant decidedAt);

    @Update("UPDATE im_confirmations SET status = #{status}, decided_at = #{decidedAt} "
            + "WHERE run_id = #{runId} AND status = 'PENDING'")
    int closePendingByRun(@Param("runId") long runId, @Param("status") String status,
            @Param("decidedAt") Instant decidedAt);

    @Select("SELECT " + COLS + " FROM im_confirmations "
            + "WHERE status = 'PENDING' AND expires_at < #{now} ORDER BY id ASC LIMIT 50")
    List<ImConfirmationRow> listExpired(@Param("now") Instant now);
}
