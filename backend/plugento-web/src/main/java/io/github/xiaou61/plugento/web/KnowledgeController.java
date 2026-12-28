package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 知识库管理与引用查询接口（可选模块 plugento-knowledge 未启用时统一返回 404）。 */
@RestController
@RequestMapping("/api/v1")
public class KnowledgeController {

    public record KnowledgeBaseInput(String key, String name, String description, Boolean enabled) {}

    public record SearchRequest(String query, Integer topK) {}

    public record EvalRequest(List<KnowledgeApi.EvalCaseInput> cases, Integer topK) {}

    public record SourceInput(String name, String connectorType, String config, java.util.Map<String, String> secrets) {}

    private final ObjectProvider<KnowledgeApi> knowledgeApi;
    private final ChatApi chatApi;
    private final PlatformSettingsApi settingsApi;

    public KnowledgeController(ObjectProvider<KnowledgeApi> knowledgeApi, ChatApi chatApi,
            PlatformSettingsApi settingsApi) {
        this.knowledgeApi = knowledgeApi;
        this.chatApi = chatApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/admin/knowledge-bases")
    public PageResult<KnowledgeApi.KnowledgeBaseView> listBases(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listBases(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "knowledge.create", description = "新增知识库", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases")
    public KnowledgeApi.KnowledgeBaseView createBase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody KnowledgeBaseInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).createBase(user.workspaceId(), user.userId(), input.key(), input.name(),
                input.description(), input.enabled());
    }

    @AuditAction(action = "knowledge.update", description = "修改知识库", targetType = "knowledge-base")
    @PatchMapping("/admin/knowledge-bases/{kbKey}")
    public KnowledgeApi.KnowledgeBaseView updateBase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody KnowledgeBaseInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).updateBase(user.workspaceId(), kbKey, input.name(), input.description(), input.enabled());
    }

    @AuditAction(action = "knowledge.delete", description = "删除知识库", targetType = "knowledge-base")
    @DeleteMapping("/admin/knowledge-bases/{kbKey}")
    public ResponseEntity<Void> deleteBase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        api(user.workspaceId()).deleteBase(user.workspaceId(), kbKey);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/documents")
    public PageResult<KnowledgeApi.DocumentView> listDocuments(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listDocuments(user.workspaceId(), kbKey, new PageQuery(page, size));
    }

    @AuditAction(action = "knowledge.document.upload", description = "上传知识文档",
            targetType = "knowledge-document")
    @PostMapping(value = "/admin/knowledge-bases/{kbKey}/documents",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public KnowledgeApi.DocumentView uploadDocument(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestParam("file") MultipartFile file) {
        try {
            return api(user.workspaceId()).uploadDocument(user.workspaceId(), user.userId(), kbKey,
                    file.getOriginalFilename(), file.getContentType(), file.getBytes());
        } catch (IOException e) {
            throw new IllegalArgumentException("读取上传文件失败");
        }
    }

    @AuditAction(action = "knowledge.document.delete", description = "删除知识文档",
            targetType = "knowledge-document")
    @DeleteMapping("/admin/knowledge-bases/{kbKey}/documents/{id}")
    public ResponseEntity<Void> deleteDocument(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        api(user.workspaceId()).deleteDocument(user.workspaceId(), kbKey, id);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "knowledge.document.reindex", description = "重建知识文档索引",
            targetType = "knowledge-document")
    @PostMapping("/admin/knowledge-bases/{kbKey}/documents/{id}/reindex")
    public KnowledgeApi.DocumentView reindexDocument(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).reindexDocument(user.workspaceId(), kbKey, id);
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/documents/{id}/chunks")
    public List<KnowledgeApi.ChunkView> listChunks(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).listChunks(user.workspaceId(), kbKey, id);
    }

    @AuditAction(action = "knowledge.document.reindex", description = "重建知识库文档索引",
            targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/reindex")
    public java.util.Map<String, Integer> reindexBase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return java.util.Map.of("reindexed", api(user.workspaceId()).reindexBase(user.workspaceId(), kbKey));
    }

    @PostMapping("/admin/knowledge-bases/{kbKey}/search")
    public List<KnowledgeApi.SearchHit> search(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody SearchRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).search(user.workspaceId(), kbKey, request.query(), request.topK() == null ? 5 : request.topK());
    }

    @AuditAction(action = "knowledge.evaluate", description = "知识库召回质量评测", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/evaluate")
    public KnowledgeApi.EvalResult evaluate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody(required = false) EvalRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).evaluate(user.workspaceId(), kbKey, request.cases(),
                request.topK() == null ? 5 : request.topK());
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/sources")
    public List<KnowledgeApi.KnowledgeSourceView> listSources(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return api(user.workspaceId()).listSources(user.workspaceId(), kbKey);
    }

    @AuditAction(action = "knowledge.source.create", description = "登记知识文档源", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/sources")
    public KnowledgeApi.KnowledgeSourceView createSource(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody(required = false) SourceInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).createSource(user.workspaceId(), user.userId(), kbKey, input.name(),
                input.connectorType(), input.config(), input.secrets());
    }

    @AuditAction(action = "knowledge.source.delete", description = "删除知识文档源", targetType = "knowledge-base")
    @DeleteMapping("/admin/knowledge-bases/{kbKey}/sources/{id}")
    public ResponseEntity<Void> deleteSource(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        api(user.workspaceId()).deleteSource(user.workspaceId(), kbKey, id);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "knowledge.source.sync", description = "同步知识文档源", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/sources/{id}/sync")
    public KnowledgeApi.SourceSyncResult syncSource(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).syncSource(user.workspaceId(), user.userId(), kbKey, id);
    }

    @GetMapping("/admin/knowledge-embedding")
    public KnowledgeApi.EmbeddingView getEmbedding(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).getEmbedding(user.workspaceId());
    }

    @AuditAction(action = "knowledge.embedding.update", description = "修改 Embedding 配置",
            targetType = "knowledge-embedding")
    @PutMapping("/admin/knowledge-embedding")
    public KnowledgeApi.EmbeddingView saveEmbedding(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody KnowledgeApi.EmbeddingInput input) {
        return api(user.workspaceId()).saveEmbedding(user.workspaceId(), input);
    }

    @AuditAction(action = "knowledge.embedding.test", description = "测试 Embedding 连接",
            targetType = "knowledge-embedding")
    @PostMapping("/admin/knowledge-embedding/test")
    public KnowledgeApi.EmbeddingTestResult testEmbedding(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) KnowledgeApi.EmbeddingInput input) {
        return api(user.workspaceId()).testEmbedding(user.workspaceId(), input);
    }

    @GetMapping("/runs/{runId}/citations")
    public List<KnowledgeApi.CitationView> runCitations(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long runId) {
        chatApi.getRun(user.workspaceId(), user.userId(), runId);
        return api(user.workspaceId()).listCitations(user.workspaceId(), runId);
    }

    private KnowledgeApi api(long workspaceId) {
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
