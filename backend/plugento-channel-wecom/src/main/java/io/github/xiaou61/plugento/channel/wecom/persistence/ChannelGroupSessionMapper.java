package io.github.xiaou61.plugento.channel.wecom.persistence;

import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 群聊会话归属（与 IM 渠道共用 im_group_sessions 表，ADR-0086）。 */
@Mapper
public interface ChannelGroupSessionMapper {

    @Select("""
            SELECT id, workspace_id, channel_type, channel_key, conversation_id, session_id, owner_user_id,
                   last_run_id, last_trigger_external_user_id, created_at, updated_at
            FROM im_group_sessions
            WHERE channel_type = #{channelType} AND channel_key = #{channelKey}
              AND conversation_id = #{conversationId}
            """)
    Optional<ChannelGroupSessionRow> find(@Param("channelType") String channelType,
            @Param("channelKey") String channelKey, @Param("conversationId") String conversationId);

    @Insert("""
            INSERT INTO im_group_sessions (workspace_id, channel_type, channel_key, conversation_id, session_id,
                                           owner_user_id, last_run_id, last_trigger_external_user_id,
                                           created_at, updated_at)
            VALUES (#{workspaceId}, #{channelType}, #{channelKey}, #{conversationId}, #{sessionId},
                    #{ownerUserId}, #{lastRunId}, #{lastTriggerExternalUserId}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ChannelGroupSessionRow row);

    @Update("""
            UPDATE im_group_sessions SET session_id = #{sessionId}, last_run_id = #{lastRunId},
                   last_trigger_external_user_id = #{lastTriggerExternalUserId}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int update(ChannelGroupSessionRow row);
}
