package io.github.xiaou61.plugento.channel.im.persistence;

import java.time.Instant;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ImInboundMapper {

    @Insert("""
            INSERT IGNORE INTO im_inbound_messages (channel_id, msg_id, created_at)
            VALUES (#{channelId}, #{msgId}, #{createdAt})
            """)
    int insertIgnore(@Param("channelId") long channelId, @Param("msgId") String msgId,
            @Param("createdAt") Instant createdAt);
}
