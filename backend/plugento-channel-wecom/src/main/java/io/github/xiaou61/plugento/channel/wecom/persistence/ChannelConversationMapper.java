package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ChannelConversationMapper {

    @Select("""
            SELECT id, workspace_id, channel_id, external_user_id, user_id, session_id, agent_profile_id,
                   last_run_id, created_at, updated_at
            FROM channel_conversations WHERE channel_id = #{channelId} AND external_user_id = #{externalUserId}
            """)
    Optional<ChannelConversationRow> find(@Param("channelId") long channelId,
            @Param("externalUserId") String externalUserId);

    @Insert("""
            INSERT INTO channel_conversations (workspace_id, channel_id, external_user_id, user_id, session_id,
                                               agent_profile_id, last_run_id, created_at, updated_at)
            VALUES (#{workspaceId}, #{channelId}, #{externalUserId}, #{userId}, #{sessionId},
                    #{agentProfileId}, #{lastRunId}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ChannelConversationRow row);

    @Update("""
            UPDATE channel_conversations SET user_id = #{userId}, session_id = #{sessionId},
                   agent_profile_id = #{agentProfileId}, last_run_id = #{lastRunId}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(ChannelConversationRow row);
}
