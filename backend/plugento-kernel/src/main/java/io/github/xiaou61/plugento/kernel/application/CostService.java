package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.admin.CostAdminApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.persistence.CostBudgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.CostBudgetRow;
import io.github.xiaou61.plugento.kernel.persistence.CostStatsMapper;
import io.github.xiaou61.plugento.kernel.persistence.CostStatsRow;
import io.github.xiaou61.plugento.kernel.persistence.ModelPriceMapper;
import io.github.xiaou61.plugento.kernel.persistence.ModelPriceRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 成本与配额治理（Cost Guard，ADR-0093）：模型单价表（含 cached token 计价）、
 * 成本归因报表（按模型/Agent/用户）、工作区/Agent/用户日/月预算与运行前硬停。
 * 默认无单价/无预算时零行为：只在配置了单价后计算成本，配置预算后才拦截。
 */
@Service
public class CostService implements CostAdminApi {

    private static final Set<String> SCOPES = Set.of("WORKSPACE", "AGENT", "USER");
    private static final Set<String> PERIODS = Set.of("DAILY", "MONTHLY");
    private static final Pattern CURRENCY = Pattern.compile("^[A-Z]{3,8}$");
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP);
    private static final long PRICE_CACHE_TTL_MS = 30_000;

    private final ModelPriceMapper priceMapper;
    private final CostBudgetMapper budgetMapper;
    private final CostStatsMapper statsMapper;
    private final Map<Long, PriceCache> priceCache = new ConcurrentHashMap<>();

    public CostService(ModelPriceMapper priceMapper, CostBudgetMapper budgetMapper, CostStatsMapper statsMapper) {
        this.priceMapper = priceMapper;
        this.budgetMapper = budgetMapper;
        this.statsMapper = statsMapper;
    }

    // ---------- 模型单价 ----------

    @Override
    public PageResult<ModelPriceView> listPrices(long workspaceId, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        List<ModelPriceView> items = priceMapper.listByWorkspace(workspaceId).stream()
                .map(CostService::toPriceView).toList();
        return PageResult.slice(items, page);
    }

    @Override
    @Transactional
    public ModelPriceView createPrice(long workspaceId, ModelPriceInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        ModelPriceRow row = new ModelPriceRow();
        row.workspaceId = workspaceId;
        row.modelPattern = requirePattern(input.modelPattern());
        row.inputPricePerM = requirePrice(input.inputPricePerM(), "inputPricePerM", true);
        row.outputPricePerM = requirePrice(input.outputPricePerM(), "outputPricePerM", true);
        row.cachedInputPricePerM = requirePrice(input.cachedInputPricePerM(), "cachedInputPricePerM", false);
        row.currency = normalizeCurrency(input.currency() == null ? "CNY" : input.currency());
        row.enabled = input.enabled() == null || input.enabled();
        if (priceMapper.findByPattern(workspaceId, row.modelPattern).isPresent()) {
            throw new IllegalArgumentException("模型单价模式已存在：" + row.modelPattern);
        }
        Instant now = Instant.now();
        row.createdAt = now;
        row.updatedAt = now;
        try {
            priceMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("模型单价模式已存在：" + row.modelPattern);
        }
        invalidatePrices(workspaceId);
        ModelPriceView view = toPriceView(row);
        AuditChanges.record("model-price", null, priceSnapshot(view));
        return view;
    }

    @Override
    @Transactional
    public ModelPriceView updatePrice(long workspaceId, long id, ModelPriceInput input) {
        ModelPriceRow row = priceMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("模型单价不存在：" + id));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        ModelPriceView before = toPriceView(row);
        if (input.modelPattern() != null) {
            String pattern = requirePattern(input.modelPattern());
            if (!pattern.equals(row.modelPattern)) {
                priceMapper.findByPattern(workspaceId, pattern)
                        .filter(other -> !other.id.equals(row.id))
                        .ifPresent(other -> {
                            throw new IllegalArgumentException("模型单价模式已存在：" + pattern);
                        });
                row.modelPattern = pattern;
            }
        }
        if (input.inputPricePerM() != null) {
            row.inputPricePerM = requirePrice(input.inputPricePerM(), "inputPricePerM", true);
        }
        if (input.outputPricePerM() != null) {
            row.outputPricePerM = requirePrice(input.outputPricePerM(), "outputPricePerM", true);
        }
        if (input.cachedInputPricePerM() != null) {
            row.cachedInputPricePerM = requirePrice(input.cachedInputPricePerM(), "cachedInputPricePerM", false);
        }
        if (input.currency() != null) {
            row.currency = normalizeCurrency(input.currency());
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        priceMapper.update(row);
        invalidatePrices(workspaceId);
        ModelPriceView after = toPriceView(row);
        AuditChanges.record("model-price", priceSnapshot(before), priceSnapshot(after));
        return after;
    }

    @Override
    @Transactional
    public void deletePrice(long workspaceId, long id) {
        ModelPriceRow row = priceMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("模型单价不存在：" + id));
        priceMapper.delete(id, workspaceId);
        invalidatePrices(workspaceId);
        AuditChanges.record("model-price", priceSnapshot(toPriceView(row)), null);
    }

    // ---------- 成本预算 ----------

    @Override
    public PageResult<BudgetView> listBudgets(long workspaceId, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        List<BudgetView> items = budgetMapper.listByWorkspace(workspaceId).stream()
                .map(CostService::toBudgetView).toList();
        return PageResult.slice(items, page);
    }

    @Override
    @Transactional
    public BudgetView createBudget(long workspaceId, long userId, BudgetInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        CostBudgetRow row = new CostBudgetRow();
        row.workspaceId = workspaceId;
        row.scope = normalizeScope(input.scope());
        row.targetId = normalizeTarget(row.scope, input.targetId());
        row.period = normalizePeriod(input.period());
        row.limitAmount = requireLimit(input.limitAmount());
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        if (budgetMapper.findByKey(workspaceId, row.scope, row.targetId, row.period).isPresent()) {
            throw new IllegalArgumentException("相同范围/对象/周期的成本预算已存在");
        }
        Instant now = Instant.now();
        row.createdAt = now;
        row.updatedAt = now;
        try {
            budgetMapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("相同范围/对象/周期的成本预算已存在");
        }
        BudgetView view = toBudgetView(row);
        AuditChanges.record("cost-budget", null, budgetSnapshot(view));
        return view;
    }

    @Override
    @Transactional
    public BudgetView updateBudget(long workspaceId, long id, BudgetInput input) {
        CostBudgetRow row = budgetMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("成本预算不存在：" + id));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        BudgetView before = toBudgetView(row);
        if (input.scope() != null) {
            row.scope = normalizeScope(input.scope());
        }
        if (input.scope() != null || input.targetId() != null) {
            row.targetId = normalizeTarget(row.scope, input.targetId() == null ? row.targetId : input.targetId());
        }
        if (input.period() != null) {
            row.period = normalizePeriod(input.period());
        }
        if (input.limitAmount() != null) {
            row.limitAmount = requireLimit(input.limitAmount());
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        budgetMapper.findByKey(workspaceId, row.scope, row.targetId, row.period)
                .filter(other -> !other.id.equals(row.id))
                .ifPresent(other -> {
                    throw new IllegalArgumentException("相同范围/对象/周期的成本预算已存在");
                });
        row.updatedAt = Instant.now();
        budgetMapper.update(row);
        BudgetView after = toBudgetView(row);
        AuditChanges.record("cost-budget", budgetSnapshot(before), budgetSnapshot(after));
        return after;
    }

    @Override
    @Transactional
    public void deleteBudget(long workspaceId, long id) {
        CostBudgetRow row = budgetMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("成本预算不存在：" + id));
        budgetMapper.delete(id, workspaceId);
        AuditChanges.record("cost-budget", budgetSnapshot(toBudgetView(row)), null);
    }

    @Override
    public List<BudgetStatusView> listBudgetStatuses(long workspaceId) {
        List<BudgetStatusView> out = new ArrayList<>();
        Instant now = Instant.now();
        for (CostBudgetRow budget : budgetMapper.listByWorkspace(workspaceId)) {
            PeriodBounds bounds = periodBounds(budget.period, now);
            BigDecimal used = usedAmount(workspaceId, budget.scope, budget.targetId, bounds.from(), bounds.to());
            BigDecimal limit = budget.limitAmount == null ? BigDecimal.ZERO : budget.limitAmount;
            int percent = limit.compareTo(BigDecimal.ZERO) <= 0 ? 0
                    : Math.min(999, used.multiply(BigDecimal.valueOf(100))
                            .divide(limit, 0, RoundingMode.HALF_UP).intValue());
            boolean enabled = budget.enabled == null || budget.enabled;
            boolean exceeded = enabled && limit.compareTo(BigDecimal.ZERO) > 0
                    && used.compareTo(limit) >= 0;
            out.add(new BudgetStatusView(budget.id == null ? 0 : budget.id, budget.scope,
                    budget.targetId == null ? 0 : budget.targetId, targetName(workspaceId, budget),
                    budget.period, limit.setScale(4, RoundingMode.HALF_UP),
                    used.setScale(6, RoundingMode.HALF_UP), percent, exceeded, bounds.from(), bounds.to()));
        }
        return out;
    }

    // ---------- 报表 ----------

    @Override
    public CostReportView report(long workspaceId, int days) {
        int window = days <= 0 ? 30 : Math.min(365, days);
        Instant to = Instant.now();
        Instant from = to.minus(window, ChronoUnit.DAYS);
        CostStatsRow total = statsMapper.totalByWorkspace(workspaceId, from, to);
        String currency = defaultCurrency(workspaceId);
        List<ModelCostStat> byModel = statsMapper.byModel(workspaceId, from, to).stream()
                .map(row -> new ModelCostStat(nvl(row.groupName), nvl(row.requests), nvl(row.promptTokens),
                        nvl(row.completionTokens), nvl(row.cachedTokens), money(row.costAmount), currency))
                .toList();
        List<CostBreakdownRow> byAgent = statsMapper.byAgent(workspaceId, from, to).stream()
                .map(CostService::breakdownRow).toList();
        List<CostBreakdownRow> byUser = statsMapper.byUser(workspaceId, from, to).stream()
                .map(CostService::breakdownRow).toList();
        return new CostReportView(window, from, to, money(total == null ? null : total.costAmount), currency,
                total == null ? 0 : nvl(total.requests),
                total == null ? 0 : nvl(total.promptTokens),
                total == null ? 0 : nvl(total.completionTokens),
                total == null ? 0 : nvl(total.cachedTokens), byModel, byAgent, byUser);
    }

    // ---------- 计价与预算拦截 ----------

    public record Quote(BigDecimal amount, String currency) {}

    private record PriceCache(List<ModelPriceRow> prices, long loadedAt) {}

    /** 按工作区模型单价计算一次模型调用成本；未配置匹配单价时返回 null（不写成本）。 */
    public Quote quote(long workspaceId, String model, int promptTokens, int completionTokens, int cachedTokens) {
        ModelPriceRow price = findPrice(workspaceId, model);
        if (price == null) {
            return null;
        }
        BigDecimal prompt = BigDecimal.valueOf(Math.max(0, promptTokens));
        BigDecimal cached = BigDecimal.valueOf(Math.max(0, Math.min(cachedTokens, promptTokens)));
        BigDecimal uncached = prompt.subtract(cached);
        BigDecimal completion = BigDecimal.valueOf(Math.max(0, completionTokens));
        BigDecimal amount = uncached.multiply(nvl(price.inputPricePerM))
                .add(cached.multiply(nvl(price.cachedInputPricePerM)))
                .add(completion.multiply(nvl(price.outputPricePerM)))
                .divide(MILLION, 6, RoundingMode.HALF_UP);
        return new Quote(amount, price.currency == null || price.currency.isBlank() ? "CNY" : price.currency);
    }

    /** 运行前检查工作区/Agent/用户预算（ChatService 调用，超限抛 QuotaExceededException → HTTP 429）。 */
    public void assertBudgets(long workspaceId, Long agentProfileId, Long userId) {
        List<CostBudgetRow> budgets = budgetMapper.listEnabled(workspaceId);
        if (budgets.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (CostBudgetRow budget : budgets) {
            if (!applies(budget, agentProfileId, userId)) {
                continue;
            }
            PeriodBounds bounds = periodBounds(budget.period, now);
            BigDecimal used = usedAmount(workspaceId, budget.scope, budget.targetId, bounds.from(), bounds.to());
            if (budget.limitAmount != null && budget.limitAmount.compareTo(BigDecimal.ZERO) > 0
                    && used.compareTo(budget.limitAmount) >= 0) {
                throw new QuotaExceededException(budgetMessage(budget, used));
            }
        }
    }

    /** 模型调用前的兜底检查（ModelGatewayImpl 调用）：只拦工作区级预算，防止多步循环持续烧预算。 */
    public void assertWorkspaceBudget(long workspaceId) {
        List<CostBudgetRow> budgets = budgetMapper.listEnabled(workspaceId);
        if (budgets.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        for (CostBudgetRow budget : budgets) {
            if (!"WORKSPACE".equals(budget.scope)) {
                continue;
            }
            PeriodBounds bounds = periodBounds(budget.period, now);
            BigDecimal used = statsMapper.usedByWorkspace(workspaceId, bounds.from(), bounds.to());
            if (budget.limitAmount != null && budget.limitAmount.compareTo(BigDecimal.ZERO) > 0
                    && used.compareTo(budget.limitAmount) >= 0) {
                throw new QuotaExceededException(budgetMessage(budget, used));
            }
        }
    }

    private static boolean applies(CostBudgetRow budget, Long agentProfileId, Long userId) {
        return switch (budget.scope == null ? "" : budget.scope) {
            case "WORKSPACE" -> true;
            case "AGENT" -> agentProfileId != null && budget.targetId != null
                    && budget.targetId.equals(agentProfileId);
            case "USER" -> userId != null && budget.targetId != null && budget.targetId.equals(userId);
            default -> false;
        };
    }

    private String budgetMessage(CostBudgetRow budget, BigDecimal used) {
        String scope = switch (budget.scope) {
            case "AGENT" -> "Agent";
            case "USER" -> "用户";
            default -> "工作区";
        };
        String period = "MONTHLY".equals(budget.period) ? "当月" : "当日";
        return scope + period + "成本预算已用尽：已用 " + used.stripTrailingZeros().toPlainString()
                + " / 限额 " + budget.limitAmount.stripTrailingZeros().toPlainString()
                + "；请调整预算或等待下一周期";
    }

    private BigDecimal usedAmount(long workspaceId, String scope, Long targetId, Instant from, Instant to) {
        if (scope == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal used = switch (scope) {
            case "WORKSPACE" -> statsMapper.usedByWorkspace(workspaceId, from, to);
            case "AGENT" -> targetId == null ? BigDecimal.ZERO
                    : statsMapper.usedByAgent(workspaceId, targetId, from, to);
            case "USER" -> targetId == null ? BigDecimal.ZERO
                    : statsMapper.usedByUser(workspaceId, targetId, from, to);
            default -> BigDecimal.ZERO;
        };
        return used == null ? BigDecimal.ZERO : used;
    }

    private record PeriodBounds(Instant from, Instant to) {}

    private static PeriodBounds periodBounds(String period, Instant now) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.ofInstant(now, zone);
        if ("MONTHLY".equals(period)) {
            LocalDate start = today.withDayOfMonth(1);
            return new PeriodBounds(start.atStartOfDay(zone).toInstant(),
                    start.plusMonths(1).atStartOfDay(zone).toInstant());
        }
        return new PeriodBounds(today.atStartOfDay(zone).toInstant(),
                today.plusDays(1).atStartOfDay(zone).toInstant());
    }

    private String targetName(long workspaceId, CostBudgetRow budget) {
        return switch (budget.scope == null ? "" : budget.scope) {
            case "AGENT" -> {
                String name = budget.targetId == null ? null : statsMapper.agentName(workspaceId, budget.targetId);
                yield name == null || name.isBlank() ? "Agent #" + budget.targetId : name;
            }
            case "USER" -> {
                String name = budget.targetId == null ? null : statsMapper.userName(budget.targetId);
                yield name == null || name.isBlank() ? "用户 #" + budget.targetId : name;
            }
            default -> "工作区";
        };
    }

    // ---------- 单价匹配与缓存 ----------

    private ModelPriceRow findPrice(long workspaceId, String model) {
        if (model == null || model.isBlank()) {
            return null;
        }
        List<ModelPriceRow> prices = prices(workspaceId);
        ModelPriceRow wildcard = null;
        String bestPrefix = null;
        for (ModelPriceRow price : prices) {
            if (price.modelPattern == null || price.enabled != null && !price.enabled) {
                continue;
            }
            if (model.equals(price.modelPattern)) {
                return price;
            }
            if (price.modelPattern.endsWith("*")) {
                String prefix = price.modelPattern.substring(0, price.modelPattern.length() - 1);
                if (model.startsWith(prefix) && (bestPrefix == null || prefix.length() > bestPrefix.length())) {
                    bestPrefix = prefix;
                    wildcard = price;
                }
            }
        }
        return wildcard;
    }

    private List<ModelPriceRow> prices(long workspaceId) {
        long now = System.currentTimeMillis();
        PriceCache cached = priceCache.get(workspaceId);
        if (cached != null && now - cached.loadedAt < PRICE_CACHE_TTL_MS) {
            return cached.prices();
        }
        List<ModelPriceRow> rows = priceMapper.listByWorkspace(workspaceId);
        priceCache.put(workspaceId, new PriceCache(rows, now));
        return rows;
    }

    private void invalidatePrices(long workspaceId) {
        priceCache.remove(workspaceId);
    }

    private String defaultCurrency(long workspaceId) {
        for (ModelPriceRow price : prices(workspaceId)) {
            if (price.enabled == null || price.enabled) {
                if (price.currency != null && !price.currency.isBlank()) {
                    return price.currency;
                }
            }
        }
        return "CNY";
    }

    // ---------- 校验 ----------

    private static String requirePattern(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("modelPattern 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > 128) {
            throw new IllegalArgumentException("modelPattern 长度不能超过 128");
        }
        int star = trimmed.indexOf('*');
        if (star >= 0 && (star != trimmed.length() - 1 || trimmed.indexOf('*', star + 1) >= 0)) {
            throw new IllegalArgumentException("modelPattern 仅在末尾允许一个通配符 *");
        }
        return trimmed;
    }

    private static BigDecimal requirePrice(BigDecimal value, String field, boolean required) {
        if (value == null) {
            if (required) {
                throw new IllegalArgumentException(field + " 不能为空");
            }
            return BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);
        }
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(field + " 不能为负数");
        }
        if (value.compareTo(BigDecimal.valueOf(99_999_999L)) > 0) {
            throw new IllegalArgumentException(field + " 超出允许范围");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private static String normalizeCurrency(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(normalized).matches()) {
            throw new IllegalArgumentException("currency 需为 3~8 位大写字母（如 CNY、USD）");
        }
        return normalized;
    }

    private static String normalizeScope(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(normalized)) {
            throw new IllegalArgumentException("scope 只支持 WORKSPACE、AGENT 或 USER");
        }
        return normalized;
    }

    private static String normalizePeriod(String value) {
        String normalized = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!PERIODS.contains(normalized)) {
            throw new IllegalArgumentException("period 只支持 DAILY 或 MONTHLY");
        }
        return normalized;
    }

    private static long normalizeTarget(String scope, Long targetId) {
        if ("WORKSPACE".equals(scope)) {
            return 0L;
        }
        if (targetId == null || targetId <= 0) {
            throw new IllegalArgumentException(scope + " 预算需提供有效的 targetId");
        }
        return targetId;
    }

    private static BigDecimal requireLimit(BigDecimal value) {
        if (value == null) {
            throw new IllegalArgumentException("limitAmount 不能为空");
        }
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("limitAmount 必须大于 0");
        }
        if (value.compareTo(BigDecimal.valueOf(999_999_999_999L)) > 0) {
            throw new IllegalArgumentException("limitAmount 超出允许范围");
        }
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    // ---------- 视图与工具 ----------

    private static ModelPriceView toPriceView(ModelPriceRow row) {
        return new ModelPriceView(row.id == null ? 0 : row.id, row.modelPattern, nvl(row.inputPricePerM),
                nvl(row.outputPricePerM), nvl(row.cachedInputPricePerM),
                row.currency == null || row.currency.isBlank() ? "CNY" : row.currency,
                row.enabled == null || row.enabled, row.createdAt, row.updatedAt);
    }

    private static BudgetView toBudgetView(CostBudgetRow row) {
        return new BudgetView(row.id == null ? 0 : row.id, row.scope, row.targetId == null ? 0 : row.targetId,
                row.period, row.limitAmount == null ? BigDecimal.ZERO : row.limitAmount,
                row.enabled == null || row.enabled, row.createdBy == null ? 0 : row.createdBy,
                row.createdAt, row.updatedAt);
    }

    private static CostBreakdownRow breakdownRow(CostStatsRow row) {
        return new CostBreakdownRow(row.groupId, nvl(row.groupName), nvl(row.requests), nvl(row.promptTokens),
                nvl(row.completionTokens), nvl(row.cachedTokens), money(row.costAmount));
    }

    private static Map<String, Object> priceSnapshot(ModelPriceView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("modelPattern", view.modelPattern());
        snap.put("inputPricePerM", view.inputPricePerM());
        snap.put("outputPricePerM", view.outputPricePerM());
        snap.put("cachedInputPricePerM", view.cachedInputPricePerM());
        snap.put("currency", view.currency());
        snap.put("enabled", view.enabled());
        return snap;
    }

    private static Map<String, Object> budgetSnapshot(BudgetView view) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("scope", view.scope());
        snap.put("targetId", view.targetId());
        snap.put("period", view.period());
        snap.put("limitAmount", view.limitAmount());
        snap.put("enabled", view.enabled());
        return snap;
    }

    private static BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP) : value;
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? ZERO : value.setScale(6, RoundingMode.HALF_UP);
    }

    private static long nvl(Long value) {
        return value == null ? 0L : value;
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }
}
