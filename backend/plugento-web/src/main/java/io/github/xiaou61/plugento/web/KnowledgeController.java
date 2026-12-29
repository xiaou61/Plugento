package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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

    public record KnowledgeBaseInput(String key, String name, String description, Boolean enabled,
            Long embeddingProfileId) {}

    public record SearchRequest(String query, Integer topK, Integer mode, Boolean debug, List<String> tags) {}

    public record EvalRequest(List<KnowledgeApi.EvalCaseInput> cases, Integer topK) {}

    public record SourceInput(String name, String connectorType, String config, java.util.Map<String, String> secrets,
            Integer syncIntervalMinutes) {}

    public record SourceUpdateRequest(String name, String config, java.util.Map<String, String> secrets,
            Integer syncIntervalMinutes) {}

    public record DocumentTagsRequest(List<String> tags) {}

    public record EvalSetRequest(String name, List<KnowledgeApi.EvalCaseInput> cases) {}

    public record TokenRequest(String name, List<String> kbKeys, Integer expiresInDays, List<String> tools,
            Integer rateLimitPerMinute) {}

    public record ChunkEditRequest(String text) {}

    public record WikiEditRequest(String title, String contentMd) {}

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
                input.description(), input.enabled(), input.embeddingProfileId());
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
        return api(user.workspaceId()).updateBase(user.workspaceId(), kbKey, input.name(), input.description(),
                input.enabled(), input.embeddingProfileId());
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
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "force", required = false, defaultValue = "false") boolean force) {
        try {
            return api(user.workspaceId()).uploadDocument(user.workspaceId(), user.userId(), kbKey,
                    file.getOriginalFilename(), file.getContentType(), file.getBytes(), force);
        } catch (IOException e) {
            throw new IllegalArgumentException("读取上传文件失败");
        }
    }

    @AuditAction(action = "knowledge.document.update", description = "修改知识文档标签",
            targetType = "knowledge-document")
    @PatchMapping("/admin/knowledge-bases/{kbKey}/documents/{id}")
    public KnowledgeApi.DocumentView updateDocumentTags(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id,
            @RequestBody(required = false) DocumentTagsRequest request) {
        return api(user.workspaceId()).updateDocumentTags(user.workspaceId(), kbKey, id,
                request == null ? List.of() : request.tags());
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/documents/{id}/download")
    public ResponseEntity<byte[]> downloadDocument(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        KnowledgeApi.DocumentFile file = api(user.workspaceId()).downloadDocument(user.workspaceId(), kbKey, id);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8).build());
        headers.setContentType(MediaType.parseMediaType(file.contentType()));
        return ResponseEntity.ok().headers(headers).body(file.content());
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

    @AuditAction(action = "knowledge.chunk.update", description = "编辑知识库分块", targetType = "knowledge-chunk")
    @PatchMapping("/admin/knowledge-bases/{kbKey}/chunks/{chunkId}")
    public KnowledgeApi.ChunkView updateChunk(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long chunkId,
            @RequestBody(required = false) ChunkEditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).updateChunk(user.workspaceId(), user.userId(), kbKey, chunkId,
                request.text());
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/chunks/{chunkId}/revisions")
    public List<KnowledgeApi.ChunkRevisionView> listChunkRevisions(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long chunkId) {
        return api(user.workspaceId()).listChunkRevisions(user.workspaceId(), kbKey, chunkId);
    }

    @AuditAction(action = "knowledge.chunk.rollback", description = "回滚知识库分块修订",
            targetType = "knowledge-chunk")
    @PostMapping("/admin/knowledge-bases/{kbKey}/chunks/{chunkId}/revisions/{revisionNo}/rollback")
    public KnowledgeApi.ChunkView rollbackChunk(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long chunkId,
            @PathVariable int revisionNo) {
        return api(user.workspaceId()).rollbackChunk(user.workspaceId(), user.userId(), kbKey, chunkId,
                revisionNo);
    }

    @AuditAction(action = "knowledge.wiki.compile", description = "编译知识库 Wiki 页面", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/wiki/compile")
    public KnowledgeApi.WikiCompileResult compileWiki(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return api(user.workspaceId()).compileWiki(user.workspaceId(), user.userId(), kbKey);
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/wiki/pages")
    public List<KnowledgeApi.WikiPageView> listWikiPages(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return api(user.workspaceId()).listWikiPages(user.workspaceId(), kbKey);
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}")
    public KnowledgeApi.WikiPageView getWikiPage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable String slug) {
        return api(user.workspaceId()).getWikiPage(user.workspaceId(), kbKey, slug);
    }

    @AuditAction(action = "knowledge.wiki.update", description = "编辑知识库 Wiki 页面", targetType = "knowledge-wiki")
    @PatchMapping("/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}")
    public KnowledgeApi.WikiPageView updateWikiPage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable String slug,
            @RequestBody(required = false) WikiEditRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).updateWikiPage(user.workspaceId(), user.userId(), kbKey, slug,
                request.title(), request.contentMd());
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}/revisions")
    public List<KnowledgeApi.WikiRevisionView> listWikiRevisions(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable String slug) {
        return api(user.workspaceId()).listWikiRevisions(user.workspaceId(), kbKey, slug);
    }

    @AuditAction(action = "knowledge.wiki.rollback", description = "回滚知识库 Wiki 页面",
            targetType = "knowledge-wiki")
    @PostMapping("/admin/knowledge-bases/{kbKey}/wiki/pages/{slug}/revisions/{versionNo}/rollback")
    public KnowledgeApi.WikiPageView rollbackWikiPage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable String slug,
            @PathVariable int versionNo) {
        return api(user.workspaceId()).rollbackWikiPage(user.workspaceId(), user.userId(), kbKey, slug, versionNo);
    }

    @AuditAction(action = "knowledge.document.reindex", description = "重建知识库文档索引",
            targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/reindex")
    public Map<String, Integer> reindexBase(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return Map.of("reindexed", api(user.workspaceId()).reindexBase(user.workspaceId(), kbKey));
    }

    @PostMapping("/admin/knowledge-bases/{kbKey}/search")
    public Object search(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody SearchRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        int topK = request.topK() == null ? 5 : request.topK();
        if (Boolean.TRUE.equals(request.debug())) {
            return api(user.workspaceId()).searchDebug(user.workspaceId(), kbKey, request.query(), topK,
                    request.mode(), request.tags());
        }
        return api(user.workspaceId()).search(user.workspaceId(), kbKey, request.query(), topK, request.tags());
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

    // ---------- 评测集与知识缺口 ----------

    @GetMapping("/admin/knowledge-bases/{kbKey}/eval-sets")
    public List<KnowledgeApi.EvalSetView> listEvalSets(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey) {
        return api(user.workspaceId()).listEvalSets(user.workspaceId(), kbKey);
    }

    @AuditAction(action = "knowledge.evalset.create", description = "新建知识评测集", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/eval-sets")
    public KnowledgeApi.EvalSetView createEvalSet(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestBody EvalSetRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).createEvalSet(user.workspaceId(), user.userId(), kbKey,
                new KnowledgeApi.EvalSetInput(request.name(), request.cases()));
    }

    @AuditAction(action = "knowledge.evalset.update", description = "修改知识评测集", targetType = "knowledge-base")
    @PatchMapping("/admin/knowledge-bases/{kbKey}/eval-sets/{id}")
    public KnowledgeApi.EvalSetView updateEvalSet(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id,
            @RequestBody EvalSetRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).updateEvalSet(user.workspaceId(), kbKey, id,
                new KnowledgeApi.EvalSetInput(request.name(), request.cases()));
    }

    @AuditAction(action = "knowledge.evalset.delete", description = "删除知识评测集", targetType = "knowledge-base")
    @DeleteMapping("/admin/knowledge-bases/{kbKey}/eval-sets/{id}")
    public ResponseEntity<Void> deleteEvalSet(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        api(user.workspaceId()).deleteEvalSet(user.workspaceId(), kbKey, id);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "knowledge.evalset.run", description = "运行知识评测集", targetType = "knowledge-base")
    @PostMapping("/admin/knowledge-bases/{kbKey}/eval-sets/{id}/run")
    public KnowledgeApi.EvalRunView runEvalSet(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).runEvalSet(user.workspaceId(), user.userId(), kbKey, id);
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/eval-sets/{id}/runs")
    public List<KnowledgeApi.EvalRunView> listEvalRuns(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).listEvalRuns(user.workspaceId(), kbKey, id);
    }

    @GetMapping("/admin/knowledge-bases/{kbKey}/gaps")
    public List<KnowledgeApi.GapView> listGaps(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @RequestParam(defaultValue = "7") int days,
            @RequestParam(defaultValue = "20") int limit) {
        return api(user.workspaceId()).listGaps(user.workspaceId(), kbKey, days, limit);
    }

    // ---------- 文档源 ----------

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
                input.connectorType(), input.config(), input.secrets(), input.syncIntervalMinutes());
    }

    @AuditAction(action = "knowledge.source.update", description = "修改知识文档源", targetType = "knowledge-base")
    @PatchMapping("/admin/knowledge-bases/{kbKey}/sources/{id}")
    public KnowledgeApi.KnowledgeSourceView updateSource(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id,
            @RequestBody(required = false) SourceUpdateRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return api(user.workspaceId()).updateSource(user.workspaceId(), kbKey, id, new KnowledgeApi.SourceUpdateInput(
                request.name(), request.config(), request.secrets(), request.syncIntervalMinutes()));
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

    @GetMapping("/admin/knowledge-bases/{kbKey}/sources/{id}/runs")
    public List<KnowledgeApi.SourceRunView> listSourceRuns(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable String kbKey,
            @PathVariable long id) {
        return api(user.workspaceId()).listSourceRuns(user.workspaceId(), kbKey, id);
    }

    // ---------- Embedding 配置 ----------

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

    @GetMapping("/admin/knowledge-embedding/profiles")
    public List<KnowledgeApi.EmbeddingView> listEmbeddingProfiles(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listEmbeddingProfiles(user.workspaceId());
    }

    @AuditAction(action = "knowledge.embedding.update", description = "新增 Embedding 配置",
            targetType = "knowledge-embedding")
    @PostMapping("/admin/knowledge-embedding/profiles")
    public KnowledgeApi.EmbeddingView createEmbeddingProfile(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody KnowledgeApi.EmbeddingInput input) {
        return api(user.workspaceId()).saveEmbeddingProfile(user.workspaceId(), null, input);
    }

    @AuditAction(action = "knowledge.embedding.update", description = "修改 Embedding 配置",
            targetType = "knowledge-embedding")
    @PutMapping("/admin/knowledge-embedding/profiles/{id}")
    public KnowledgeApi.EmbeddingView updateEmbeddingProfile(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody KnowledgeApi.EmbeddingInput input) {
        return api(user.workspaceId()).saveEmbeddingProfile(user.workspaceId(), id, input);
    }

    @AuditAction(action = "knowledge.embedding.update", description = "删除 Embedding 配置",
            targetType = "knowledge-embedding")
    @DeleteMapping("/admin/knowledge-embedding/profiles/{id}")
    public ResponseEntity<Void> deleteEmbeddingProfile(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        api(user.workspaceId()).deleteEmbeddingProfile(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    // ---------- 访问令牌（MCP / 开放查询） ----------

    @GetMapping("/admin/knowledge-api-tokens")
    public List<KnowledgeApi.KnowledgeTokenView> listTokens(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listTokens(user.workspaceId());
    }

    @AuditAction(action = "knowledge.token.create", description = "签发知识库访问令牌",
            targetType = "knowledge-token")
    @PostMapping("/admin/knowledge-api-tokens")
    public KnowledgeApi.KnowledgeTokenCreated createToken(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) TokenRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Instant expiresAt = null;
        if (request.expiresInDays() != null && request.expiresInDays() > 0) {
            int days = Math.min(request.expiresInDays(), 3650);
            expiresAt = Instant.now().plus(days, ChronoUnit.DAYS);
        }
        return api(user.workspaceId()).createToken(user.workspaceId(), user.userId(), request.name(),
                request.kbKeys(), expiresAt, request.tools(),
                request.rateLimitPerMinute() == null ? 0 : request.rateLimitPerMinute());
    }

    @AuditAction(action = "knowledge.token.delete", description = "吊销知识库访问令牌",
            targetType = "knowledge-token")
    @DeleteMapping("/admin/knowledge-api-tokens/{id}")
    public ResponseEntity<Void> revokeToken(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        api(user.workspaceId()).revokeToken(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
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
