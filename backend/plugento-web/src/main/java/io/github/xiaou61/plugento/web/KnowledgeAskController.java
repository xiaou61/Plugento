package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeAskApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 工作台「问知识库」接口：成员选择知识库直接问答（不建会话、不建 Run）。 */
@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeAskController {

    public record AskRequest(String question, List<String> kbKeys, List<KnowledgeAskApi.AskMessage> history,
            List<String> tags) {}

    private final ObjectProvider<KnowledgeApi> knowledgeApi;
    private final ObjectProvider<KnowledgeAskApi> askApi;
    private final PlatformSettingsApi settingsApi;

    public KnowledgeAskController(ObjectProvider<KnowledgeApi> knowledgeApi, ObjectProvider<KnowledgeAskApi> askApi,
            PlatformSettingsApi settingsApi) {
        this.knowledgeApi = knowledgeApi;
        this.askApi = askApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/bases")
    public List<KnowledgeApi.BaseBrief> bases(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        KnowledgeApi api = requireApi(user.workspaceId());
        return api.listVisibleBases(user.workspaceId(), user.userId());
    }

    @PostMapping(value = "/ask", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter ask(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody AskRequest request) {
        requireApi(user.workspaceId());
        KnowledgeAskApi ask = askApi.getIfAvailable();
        if (ask == null) {
            throw new NotFoundException("知识库模块未启用");
        }
        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new IllegalArgumentException("问题不能为空");
        }
        SseEmitter emitter = new SseEmitter(0L);
        KnowledgeAskApi.AskRequest askRequest = new KnowledgeAskApi.AskRequest(request.question(), request.kbKeys(),
                request.history() == null ? List.of() : request.history(),
                request.tags() == null ? List.of() : request.tags());
        Thread.ofVirtual().name("knowledge-ask").start(() -> ask.ask(user.workspaceId(), user.userId(), askRequest,
                delta -> send(emitter, "delta", Utils.stringifyOrFallback(Map.of("text", delta), "{}")),
                citations -> send(emitter, "citations", Utils.stringifyOrFallback(Map.of("citations", citations), "{}")),
                () -> {
                    send(emitter, "done", "{}");
                    emitter.complete();
                },
                error -> {
                    send(emitter, "error", Utils.stringifyOrFallback(Map.of("error", error == null ? "问答失败" : error), "{}"));
                    emitter.complete();
                }));
        return emitter;
    }

    private static void send(SseEmitter emitter, String name, String data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data == null ? "" : data));
        } catch (Exception ignored) {
            // 客户端断开后停止推送
        }
    }

    private KnowledgeApi requireApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "knowledge")) {
            throw new NotFoundException("知识库模块未启用");
        }
        KnowledgeApi api = knowledgeApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("知识库模块未启用");
        }
        return api;
    }
}
