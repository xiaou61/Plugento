package io.github.xiaou61.plugento.eval.persistence;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 评测运行性能基准（ADR-0095）：读取子 Run 的 usage_records 聚合 TTFT 与成本。 */
@Mapper
public interface EvalUsageMapper {

    @Select("""
            SELECT COUNT(*) AS records,
                   AVG(ttft_ms) AS avg_ttft_ms,
                   SUM(cost_amount) AS total_cost
            FROM usage_records WHERE run_id = #{runId}
            """)
    EvalUsageRow aggregateByRun(@Param("runId") long runId);
}
