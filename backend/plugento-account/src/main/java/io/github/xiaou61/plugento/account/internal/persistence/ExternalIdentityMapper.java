package io.github.xiaou61.plugento.account.internal.persistence;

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
public interface ExternalIdentityMapper {

    @Select("""
            SELECT id, provider_kind, issuer, subject, user_id, email, display_name, created_at, last_login_at
            FROM external_identities
            WHERE provider_kind = #{providerKind} AND issuer = #{issuer} AND subject = #{subject}
            """)
    Optional<ExternalIdentityRow> find(@Param("providerKind") String providerKind,
            @Param("issuer") String issuer, @Param("subject") String subject);

    @Select("""
            SELECT id, provider_kind, issuer, subject, user_id, email, display_name, created_at, last_login_at
            FROM external_identities WHERE user_id = #{userId} ORDER BY id ASC
            """)
    List<ExternalIdentityRow> listByUserId(@Param("userId") long userId);

    @Insert("""
            INSERT INTO external_identities (provider_kind, issuer, subject, user_id, email, display_name,
                                             created_at, last_login_at)
            VALUES (#{providerKind}, #{issuer}, #{subject}, #{userId}, #{email}, #{displayName},
                    #{createdAt}, #{lastLoginAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ExternalIdentityRow row);

    @Update("""
            UPDATE external_identities SET email = #{email}, display_name = #{displayName},
                   last_login_at = #{lastLoginAt}
            WHERE id = #{id}
            """)
    int updateLogin(@Param("id") long id, @Param("email") String email,
            @Param("displayName") String displayName, @Param("lastLoginAt") Instant lastLoginAt);
}
