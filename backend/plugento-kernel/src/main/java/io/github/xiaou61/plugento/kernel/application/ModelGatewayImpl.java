package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.guardrail.GuardrailApi;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.persistence.LlmProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.LlmProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.UsageRecordMapper;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 模型网关：按 Profile 解析连接信息、取 ModelProvider 槽位、记录 token 用量。
 * Profile 来源优先级：请求指定的 llm_profiles → 工作区默认 Profile → 环境变量兜底（本地/调试）。
 */
@Service
public class ModelGatewayImpl implements ModelGateway {

    private record ResolvedProfile(String providerKind, String baseUrl, String model, String apiKey) {}

    private final SlotRegistry slotRegistry;
    private final LlmProfileMapper profileMapper;
    private final UsageRecordMapper usageRecordMapper;
    private final SecretBox secretBox;
    private final GuardrailService guardrailService;
    private final CostService costService;
    private final String fallbackBaseUrl;
    private final String fallbackModel;
    private final String fallbackApiKey;

    public ModelGatewayImpl(SlotRegistry slotRegistry,
            LlmProfileMapper profileMapper,
            UsageRecordMapper usageRecordMapper,
            SecretBox secretBox,
            GuardrailService guardrailService,
            CostService costService,
            @Value("${plugento.llm.default.base-url:}") String fallbackBaseUrl,
            @Value("${plugento.llm.default.model:}") String fallbackModel,
            @Value("${plugento.llm.default.api-key:}") String fallbackApiKey) {
        this.slotRegistry = slotRegistry;
        this.profileMapper = profileMapper;
        this.usageRecordMapper = usageRecordMapper;
        this.secretBox = secretBox;
        this.guardrailService = guardrailService;
        this.costService = costService;
        this.fallbackBaseUrl = fallbackBaseUrl;
        this.fallbackModel = fallbackModel;
        this.fallbackApiKey = fallbackApiKey;
    }

    @Override
    public void stream(ModelRequest request, Consumer<ModelChunk> onChunk) {
        ResolvedProfile profile = resolve(request);
        Long workspaceId = Utils.parseLongOrNull(request.workspaceId());
        Long runId = Utils.parseLongOrNull(request.runId());
        ModelProvider provider = slotRegistry.get(SlotType.MODEL_PROVIDER, ModelProvider.class, workspaceId);
        if (workspaceId != null) {
            costService.assertWorkspaceBudget(workspaceId);
        }
        AtomicInteger promptTokens = new AtomicInteger();
        AtomicInteger completionTokens = new AtomicInteger();
        AtomicInteger cachedTokens = new AtomicInteger();
        long[] ttftMs = {-1};
        long started = System.currentTimeMillis();
        java.util.Set<String> guardHits = new java.util.LinkedHashSet<>();
        boolean[] blocked = {false};
        provider.stream(request,
                new ModelEndpoint(profile.providerKind(), profile.baseUrl(), profile.model(), profile.apiKey()),
                chunk -> {
                    if (chunk.promptTokens() != null) {
                        promptTokens.set(chunk.promptTokens());
                    }
                    if (chunk.completionTokens() != null) {
                        completionTokens.set(chunk.completionTokens());
                    }
                    if (chunk.cachedTokens() != null && chunk.cachedTokens() > 0) {
                        cachedTokens.set(chunk.cachedTokens());
                    }
                    if (ttftMs[0] < 0 && ((chunk.textDelta() != null && !chunk.textDelta().isEmpty())
                            || !chunk.toolCalls().isEmpty())) {
                        ttftMs[0] = Math.max(0, System.currentTimeMillis() - started);
                    }
                    ModelChunk next = chunk;
                    if (workspaceId != null && chunk.textDelta() != null && !chunk.textDelta().isEmpty()) {
                        GuardrailApi.GuardResult guard = guardrailService.inspectOutput(workspaceId,
                                chunk.textDelta(), new GuardrailApi.GuardContext("OUTPUT", runId, null, null, null));
                        if (guard != null && !guard.hits().isEmpty()) {
                            guardHits.addAll(guard.hits());
                            if (guard.blocked()) {
                                blocked[0] = true;
                            } else if (!guard.text().equals(chunk.textDelta())) {
                                next = new ModelChunk(guard.text(), chunk.toolCalls(), chunk.done(),
                                        chunk.promptTokens(), chunk.completionTokens(), chunk.cachedTokens());
                            }
                        }
                    }
                    if (!blocked[0]) {
                        onChunk.accept(next);
                    }
                });
        long latencyMs = System.currentTimeMillis() - started;
        if (workspaceId != null && !guardHits.isEmpty()) {
            guardrailService.recordHit(workspaceId, "OUTPUT",
                    new GuardrailApi.GuardResult(blocked[0], "", java.util.List.copyOf(guardHits)), runId, null);
        }
        if (blocked[0]) {
            throw new IllegalStateException("输出触发安全护栏策略：「" + String.join("、", guardHits) + "」，已中止");
        }
        if (workspaceId != null && runId != null) {
            CostService.Quote quote = costService.quote(workspaceId, profile.model(), promptTokens.get(),
                    completionTokens.get(), cachedTokens.get());
            usageRecordMapper.insert(workspaceId, runId, profile.model(), promptTokens.get(),
                    completionTokens.get(), cachedTokens.get(), quote == null ? null : quote.amount(),
                    quote == null ? null : quote.currency(), ttftMs[0] >= 0 ? ttftMs[0] : null,
                    latencyMs, Instant.now());
        }
    }

    private ResolvedProfile resolve(ModelRequest request) {
        LlmProfileRow profile = null;
        if (request.modelProfileId() != null && !request.modelProfileId().isBlank()) {
            Long id = Utils.parseLongOrNull(request.modelProfileId());
            if (id == null) {
                throw new IllegalStateException("模型 Profile 不存在：" + request.modelProfileId());
            }
            Long workspaceId = Utils.parseLongOrNull(request.workspaceId());
            if (workspaceId == null) {
                throw new IllegalStateException("缺少工作区上下文，无法解析模型 Profile");
            }
            profile = profileMapper.findByIdAndWorkspace(id, workspaceId)
                    .orElseThrow(() -> new IllegalStateException("模型 Profile 不存在：" + id));
        } else {
            Long workspaceId = Utils.parseLongOrNull(request.workspaceId());
            if (workspaceId != null) {
                profile = profileMapper.findDefaultByWorkspace(workspaceId).orElse(null);
            }
        }
        if (profile != null) {
            String apiKey = profile.apiKeyEnc == null || profile.apiKeyEnc.isBlank()
                    ? ""
                    : secretBox.decrypt(profile.apiKeyEnc);
            return new ResolvedProfile(
                    profile.providerKind == null ? "openai" : profile.providerKind,
                    profile.baseUrl,
                    profile.model,
                    apiKey);
        }
        if (!fallbackBaseUrl.isBlank() && !fallbackModel.isBlank()) {
            return new ResolvedProfile("openai", fallbackBaseUrl, fallbackModel, fallbackApiKey == null ? "" : fallbackApiKey);
        }
        throw new IllegalStateException(
                "模型尚未配置：请在 llm_profiles 配置默认模型，或设置 PLUGENTO_LLM_BASE_URL / PLUGENTO_LLM_MODEL / PLUGENTO_LLM_API_KEY");
    }
}
