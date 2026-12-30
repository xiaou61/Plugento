package io.github.xiaou61.plugento.channel.wecom.persistence;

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
public interface WeComChannelMapper {

    String COLS = "id, workspace_id, channel_key, name, provider_id, default_agent_profile_id, config_json, "
            + "callback_token_enc, encoding_aes_key_enc, enabled, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM wecom_channels WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<WeComChannelRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM wecom_channels WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<WeComChannelRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM wecom_channels WHERE channel_key = #{channelKey}")
    Optional<WeComChannelRow> findByKey(@Param("channelKey") String channelKey);

    @Insert("""
            INSERT INTO wecom_channels (workspace_id, channel_key, name, provider_id, default_agent_profile_id,
                                        config_json, callback_token_enc, encoding_aes_key_enc, enabled, created_by,
                                        created_at, updated_at)
            VALUES (#{workspaceId}, #{channelKey}, #{name}, #{providerId}, #{defaultAgentProfileId},
                    #{configJson}, #{callbackTokenEnc}, #{encodingAesKeyEnc}, #{enabled}, #{createdBy},
                    #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(WeComChannelRow row);

    @Update("""
            UPDATE wecom_channels SET name = #{name}, provider_id = #{providerId},
                   default_agent_profile_id = #{defaultAgentProfileId}, config_json = #{configJson},
                   callback_token_enc = #{callbackTokenEnc}, encoding_aes_key_enc = #{encodingAesKeyEnc},
                   enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(WeComChannelRow row);

    @Delete("DELETE FROM wecom_channels WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
