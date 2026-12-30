package io.github.xiaou61.plugento.knowledge.persistence;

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
public interface EmbeddingProfileMapper {

    String COLS = "id, workspace_id, name, provider_kind, base_url, model, dimensions, api_key_enc, "
            + "is_default, enabled, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM embedding_profiles WHERE workspace_id = #{workspaceId} "
            + "AND enabled = TRUE ORDER BY is_default DESC, id ASC LIMIT 1")
    Optional<EmbeddingProfileRow> findDefault(@Param("workspaceId") long workspaceId);

    /** 不按 enabled 过滤：用于配置回显/保存判断应更新哪一行，避免禁用后重复插入。 */
    @Select("SELECT " + COLS + " FROM embedding_profiles WHERE workspace_id = #{workspaceId} "
            + "ORDER BY is_default DESC, id ASC LIMIT 1")
    Optional<EmbeddingProfileRow> findAny(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM embedding_profiles WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<EmbeddingProfileRow> findById(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM embedding_profiles WHERE workspace_id = #{workspaceId} ORDER BY id ASC")
    List<EmbeddingProfileRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO embedding_profiles (workspace_id, name, provider_kind, base_url, model, dimensions,
                                            api_key_enc, is_default, enabled, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{providerKind}, #{baseUrl}, #{model}, #{dimensions},
                    #{apiKeyEnc}, #{isDefault}, #{enabled}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(EmbeddingProfileRow row);

    @Update("""
            UPDATE embedding_profiles SET name = #{name}, base_url = #{baseUrl}, model = #{model},
                   dimensions = #{dimensions}, api_key_enc = #{apiKeyEnc}, enabled = #{enabled},
                   updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(EmbeddingProfileRow row);

    @Update("UPDATE embedding_profiles SET is_default = FALSE WHERE workspace_id = #{workspaceId}")
    int clearDefault(@Param("workspaceId") long workspaceId);

    @Update("UPDATE embedding_profiles SET is_default = TRUE, enabled = TRUE, updated_at = #{now} "
            + "WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int markDefault(@Param("id") long id, @Param("workspaceId") long workspaceId, @Param("now") java.time.Instant now);

    @Delete("DELETE FROM embedding_profiles WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
