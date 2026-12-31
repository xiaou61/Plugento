package io.github.xiaou61.plugento.kernel.persistence;

import java.math.BigDecimal;
import java.time.Instant;

public class ModelPriceRow {
    public Long id;
    public Long workspaceId;
    public String modelPattern;
    public BigDecimal inputPricePerM;
    public BigDecimal outputPricePerM;
    public BigDecimal cachedInputPricePerM;
    public String currency;
    public Boolean enabled;
    public Instant createdAt;
    public Instant updatedAt;
}
