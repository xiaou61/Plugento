package io.github.xiaou61.plugento.account.internal.persistence;

import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface SsoLoginStateMapper {

    @Insert("""
            INSERT INTO sso_login_states (state_hash, provider_id, return_to, redirect_uri, code_verifier,
                                          expires_at, created_at)
            VALUES (#{stateHash}, #{providerId}, #{returnTo}, #{redirectUri}, #{codeVerifier},
                    #{expiresAt}, #{createdAt})
            """)
    int insert(SsoLoginStateRow row);

    @Select("""
            SELECT state_hash, provider_id, return_to, redirect_uri, code_verifier, expires_at, created_at
            FROM sso_login_states WHERE state_hash = #{stateHash}
            """)
    Optional<SsoLoginStateRow> findByHash(@Param("stateHash") String stateHash);

    @Delete("DELETE FROM sso_login_states WHERE state_hash = #{stateHash}")
    int deleteByHash(@Param("stateHash") String stateHash);

    @Delete("DELETE FROM sso_login_states WHERE expires_at < #{now}")
    int deleteExpired(@Param("now") Instant now);
}
