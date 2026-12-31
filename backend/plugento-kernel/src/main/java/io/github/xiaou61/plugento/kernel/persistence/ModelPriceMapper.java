package io.github.xiaou61.plugento.kernel.persistence;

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
public interface ModelPriceMapper {

    String COLS = "id, workspace_id, model_pattern, input_price_per_m, output_price_per_m, "
            + "cached_input_price_per_m, currency, enabled, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM model_prices WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<ModelPriceRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM model_prices WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<ModelPriceRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM model_prices WHERE workspace_id = #{workspaceId} "
            + "AND model_pattern = #{modelPattern}")
    Optional<ModelPriceRow> findByPattern(@Param("workspaceId") long workspaceId,
            @Param("modelPattern") String modelPattern);

    @Insert("""
            INSERT INTO model_prices (workspace_id, model_pattern, input_price_per_m, output_price_per_m,
                                      cached_input_price_per_m, currency, enabled, created_at, updated_at)
            VALUES (#{workspaceId}, #{modelPattern}, #{inputPricePerM}, #{outputPricePerM},
                    #{cachedInputPricePerM}, #{currency}, #{enabled}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(ModelPriceRow row);

    @Update("""
            UPDATE model_prices SET model_pattern = #{modelPattern}, input_price_per_m = #{inputPricePerM},
                   output_price_per_m = #{outputPricePerM}, cached_input_price_per_m = #{cachedInputPricePerM},
                   currency = #{currency}, enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(ModelPriceRow row);

    @Delete("DELETE FROM model_prices WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);
}
