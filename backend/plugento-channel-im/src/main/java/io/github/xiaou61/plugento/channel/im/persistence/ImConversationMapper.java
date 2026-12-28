package io.github.xiaou61.plugento.channel.im.persistence;

import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ImConversationMapper {

    @Select("""
            SELECT id, workspace_id, channel_id, external_user_id, user_id, session_id, agent_profile_id,
                   last_run_id, reply_target, created_at, updated_at
            FROM im_conversations WHERE channel_id = #{channelId} AND external_user_id = #{externalUserId}
            """)
    Optional<ImConversationRow> find(@Param("channelId") long channelId,
            @Param("externalUserId") String externalUserId);

    @Insert("""
            INSERT INTO im_conversations (workspace_id, channel_id, external_user_id, user_id, session_id,
                                          agent_profile_id, last_run_id, reply_target, created_at, updated_at)
            VALUES (#{workspaceId}, #{channelId}, #{externalUserId}, #{userId}, #{sessionId},
                    #{agentProfileId}, #{lastRunId}, #{replyTarget}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ImConversationRow row);

    @Update("""
            UPDATE im_conversations SET user_id = #{userId}, session_id = #{sessionId},
                   agent_profile_id = #{agentProfileId}, last_run_id = #{lastRunId}, reply_target = #{replyTarget},
                   updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(ImConversationRow row);
}
