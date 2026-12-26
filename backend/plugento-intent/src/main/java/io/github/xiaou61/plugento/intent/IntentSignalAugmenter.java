package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 意图与澄清上下文增强（ADR-0044 v2-A）：由 ChatService 仅对 NATIVE Run 调用。
 * features.intent=false 时返回空（不调模型、不写 Trace、零行为变化）；
 * intent.clarify=true 时追加静态澄清指引（无动态信号、不产生 context.augmented 事件）；
 * 仅 intent.shadow=true 时才调用 IntentSignalService 写 Trace 属性（shadow=true），promptBlock 不依赖信号。
 */
@Service
public class IntentSignalAugmenter implements ContextAugmenter {

    public static final String NAME = "intent";

    private final PlatformSettingsApi settingsApi;
    private final IntentSignalService signalService;

    public IntentSignalAugmenter(PlatformSettingsApi settingsApi, IntentSignalService signalService) {
        this.settingsApi = settingsApi;
        this.signalService = signalService;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public ContextAugmentation augment(ContextRequest request) {
        long workspaceId = request.workspaceId();
        if (!settingsApi.isFeatureEnabled(workspaceId, NAME)) {
            return ContextAugmentation.empty();
        }
        boolean clarify = settingsApi.getBoolean(workspaceId, "intent.clarify");
        boolean shadow = settingsApi.getBoolean(workspaceId, "intent.shadow");
        if (!clarify && !shadow) {
            return ContextAugmentation.empty();
        }
        String promptBlock = clarify ? IntentSignalPrompt.CLARIFY_GUIDANCE : "";
        if (!shadow) {
            return new ContextAugmentation(promptBlock, List.of(), Map.of());
        }
        String query = request.query() == null ? "" : request.query().trim();
        if (query.length() < 2) {
            return new ContextAugmentation(promptBlock, List.of(), Map.of());
        }
        IntentSignal signal = signalService.recognize(workspaceId, query);
        boolean clarifyHint = IntentSignalPrompt.clarifyHint(signal);
        Map<String, Object> attributes = IntentSignalPrompt.attributes(signal, clarifyHint);
        return new ContextAugmentation(promptBlock, List.of(), attributes);
    }
}
