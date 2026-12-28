package io.github.xiaou61.plugento.channel.im.persistence;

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
public interface ImChannelMapper {

    String COLS = "id, workspace_id, channel_type, channel_key, name, default_agent_profile_id, config_json, "
            + "secret_enc, enabled, created_by, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM im_channels WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<ImChannelRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM im_channels WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<ImChannelRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM im_channels WHERE channel_key = #{channelKey}")
    Optional<ImChannelRow> findByKey(@Param("channelKey") String channelKey);

    @Insert("""
            INSERT INTO im_channels (workspace_id, channel_type, channel_key, name, default_agent_profile_id,
                                     config_json, secret_enc, enabled, created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{channelType}, #{channelKey}, #{name}, #{defaultAgentProfileId},
                    #{configJson}, #{secretEnc}, #{enabled}, #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ImChannelRow row);

    @Update("""
            UPDATE im_channels SET name = #{name}, default_agent_profile_id = #{defaultAgentProfileId},
                   config_json = #{configJson}, secret_enc = #{secretEnc}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(ImChannelRow row);

    @Delete("DELETE FROM im_channels WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
