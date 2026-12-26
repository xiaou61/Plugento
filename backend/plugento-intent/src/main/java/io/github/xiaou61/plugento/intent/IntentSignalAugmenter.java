package io.github.xiaou61.plugento.intent;

import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 意图与澄清上下文增强：由 ChatService 仅对 NATIVE Run 调用。
 * features.intent=false 时返回空（不调模型、不写 Trace、零行为变化）；
 * 开启后始终返回信号属性（影子模式只记 Trace），clarify=true 且命中澄清条件时才注入 promptBlock。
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
        if (!settingsApi.isFeatureEnabled(request.workspaceId(), NAME)) {
            return ContextAugmentation.empty();
        }
        String query = request.query() == null ? "" : request.query().trim();
        if (query.length() < 2) {
            return ContextAugmentation.empty();
        }
        IntentSignal signal = signalService.recognize(request.workspaceId(), query);
        int minConfidence = settingsApi.getInt(request.workspaceId(), "intent.minConfidence");
        int maxQuestions = settingsApi.getInt(request.workspaceId(), "intent.maxClarifyQuestions");
        boolean clarify = settingsApi.getBoolean(request.workspaceId(), "intent.clarify");
        boolean clarifyHint = IntentSignalPrompt.clarifyHint(signal, minConfidence);
        Map<String, Object> attributes = IntentSignalPrompt.attributes(signal, clarifyHint);
        String promptBlock = IntentSignalPrompt.promptBlock(signal, clarify, clarifyHint, maxQuestions);
        return new ContextAugmentation(promptBlock, List.of(), attributes);
    }
}
