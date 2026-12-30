package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeBaseRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeDocumentRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeWikiPageMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeWikiPageRow;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeWikiRevisionMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeWikiRevisionRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 知识库 Wiki 知识编译（ADR-0065）：从 READY 文档生成互链页面与来源锚点，支持编辑、修订与回滚。 */
@Service
public class KnowledgeWikiService {

    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,119}$");
    private static final String INDEX_SLUG = "index";

    private final KnowledgeBaseMapper baseMapper;
    private final KnowledgeDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final KnowledgeWikiPageMapper pageMapper;
    private final KnowledgeWikiRevisionMapper revisionMapper;

    public KnowledgeWikiService(KnowledgeBaseMapper baseMapper, KnowledgeDocumentMapper documentMapper,
            KnowledgeChunkMapper chunkMapper, KnowledgeWikiPageMapper pageMapper,
            KnowledgeWikiRevisionMapper revisionMapper) {
        this.baseMapper = baseMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.pageMapper = pageMapper;
        this.revisionMapper = revisionMapper;
    }

    public List<KnowledgeApi.WikiPageView> listPages(long workspaceId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        return pageMapper.listByKb(workspaceId, base.id).stream().map(KnowledgeWikiService::toView).toList();
    }

    public KnowledgeApi.WikiPageView getPage(long workspaceId, String kbKey, String slug) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        return toView(requirePage(workspaceId, base, slug));
    }

    @Transactional
    public KnowledgeApi.WikiCompileResult compile(long workspaceId, long actorId, String kbKey) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        List<KnowledgeDocumentRow> docs = documentMapper.listByKb(workspaceId, base.id).stream()
                .filter(doc -> "READY".equals(doc.status) || "READY_LEXICAL".equals(doc.status))
                .toList();
        int[] counts = new int[3];
        for (KnowledgeDocumentRow doc : docs) {
            String slug = "doc-" + doc.id;
            String title = doc.name == null || doc.name.isBlank() ? slug : doc.name;
            List<KnowledgeApi.WikiSourceRef> refs = new ArrayList<>();
            String content = buildDocumentPage(workspaceId, doc, docs, refs);
            upsertPage(workspaceId, base.id, actorId, slug, title, content, refs, counts);
        }
        List<KnowledgeApi.WikiSourceRef> indexRefs = new ArrayList<>();
        for (KnowledgeDocumentRow doc : docs) {
            indexRefs.add(new KnowledgeApi.WikiSourceRef(doc.id, doc.name == null ? "" : doc.name, ""));
        }
        String indexContent = buildIndexPage(base, docs);
        upsertPage(workspaceId, base.id, actorId, INDEX_SLUG, base.name == null ? "知识索引" : base.name + " · 知识索引",
                indexContent, indexRefs, counts);
        int total = counts[0] + counts[1] + counts[2];
        return new KnowledgeApi.WikiCompileResult(counts[0], counts[1], counts[2], total);
    }

    @Transactional
    public KnowledgeApi.WikiPageView updatePage(long workspaceId, long actorId, String kbKey, String slug,
            String title, String contentMd) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeWikiPageRow page = requirePage(workspaceId, base, slug);
        String cleanTitle = requireText(title, "title", 200);
        String cleanContent = requireText(contentMd, "contentMd", 100_000);
        Instant now = Instant.now();
        snapshot(page, actorId, now);
        page.title = cleanTitle;
        page.contentMd = cleanContent;
        page.versionNo = version(page) + 1;
        page.updatedBy = actorId;
        page.updatedAt = now;
        pageMapper.updateContent(page);
        return toView(page);
    }

    public List<KnowledgeApi.WikiRevisionView> listRevisions(long workspaceId, String kbKey, String slug) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeWikiPageRow page = requirePage(workspaceId, base, slug);
        return revisionMapper.listByPage(workspaceId, page.id).stream()
                .map(row -> new KnowledgeApi.WikiRevisionView(row.versionNo == null ? 0 : row.versionNo,
                        row.title == null ? "" : row.title, row.contentMd == null ? "" : row.contentMd,
                        parseRefs(row.sourceRefsJson), row.createdAt, row.createdBy))
                .toList();
    }

    @Transactional
    public KnowledgeApi.WikiPageView rollbackPage(long workspaceId, long actorId, String kbKey, String slug,
            int versionNo) {
        KnowledgeBaseRow base = requireBase(workspaceId, kbKey);
        KnowledgeWikiPageRow page = requirePage(workspaceId, base, slug);
        KnowledgeWikiRevisionRow revision = revisionMapper.find(workspaceId, page.id, versionNo)
                .orElseThrow(() -> new NotFoundException("Wiki 修订不存在：" + versionNo));
        Instant now = Instant.now();
        snapshot(page, actorId, now);
        page.title = revision.title == null ? page.title : revision.title;
        page.contentMd = revision.contentMd == null ? "" : revision.contentMd;
        page.sourceRefsJson = revision.sourceRefsJson == null ? "[]" : revision.sourceRefsJson;
        page.versionNo = version(page) + 1;
        page.updatedBy = actorId;
        page.updatedAt = now;
        pageMapper.updateContent(page);
        return toView(page);
    }

    @Transactional
    public void deleteByKb(long workspaceId, long kbId) {
        revisionMapper.deleteByKb(workspaceId, kbId);
        pageMapper.deleteByKb(workspaceId, kbId);
    }

    @Transactional
    public void deleteDocumentPage(long workspaceId, long kbId, long documentId) {
        String slug = "doc-" + documentId;
        Optional<KnowledgeWikiPageRow> page = pageMapper.findBySlug(workspaceId, kbId, slug);
        if (page.isPresent()) {
            revisionMapper.deleteByPage(workspaceId, page.get().id);
            pageMapper.deleteById(page.get().id, workspaceId);
        }
    }

    private void upsertPage(long workspaceId, long kbId, long actorId, String slug, String title, String contentMd,
            List<KnowledgeApi.WikiSourceRef> refs, int[] counts) {
        String refsJson = Utils.stringifyOrFallback(refs, "[]");
        Instant now = Instant.now();
        Optional<KnowledgeWikiPageRow> existing = pageMapper.findBySlug(workspaceId, kbId, slug);
        if (existing.isEmpty()) {
            KnowledgeWikiPageRow row = new KnowledgeWikiPageRow();
            row.workspaceId = workspaceId;
            row.kbId = kbId;
            row.slug = slug;
            row.title = title;
            row.contentMd = contentMd;
            row.sourceRefsJson = refsJson;
            row.status = "PUBLISHED";
            row.versionNo = 1;
            row.createdBy = actorId;
            row.updatedBy = actorId;
            row.createdAt = now;
            row.updatedAt = now;
            pageMapper.insert(row);
            counts[0]++;
            return;
        }
        KnowledgeWikiPageRow row = existing.get();
        if (Objects.equals(row.title, title) && Objects.equals(row.contentMd, contentMd)
                && Objects.equals(row.sourceRefsJson, refsJson)) {
            counts[2]++;
            return;
        }
        snapshot(row, actorId, now);
        row.title = title;
        row.contentMd = contentMd;
        row.sourceRefsJson = refsJson;
        row.versionNo = version(row) + 1;
        row.updatedBy = actorId;
        row.updatedAt = now;
        pageMapper.updateContent(row);
        counts[1]++;
    }

    private String buildDocumentPage(long workspaceId, KnowledgeDocumentRow doc, List<KnowledgeDocumentRow> docs,
            List<KnowledgeApi.WikiSourceRef> refs) {
        String docName = doc.name == null ? "" : doc.name;
        StringBuilder md = new StringBuilder();
        md.append("# ").append(docName).append("\n\n");
        if (doc.summary != null && !doc.summary.isBlank()) {
            md.append("> ").append(doc.summary.replaceAll("\\s+", " ").trim()).append("\n\n");
        }
        List<KnowledgeChunkRow> chunks = chunkMapper.listByDocument(workspaceId, doc.id);
        Set<String> seenRefs = new LinkedHashSet<>();
        String lastHeading = null;
        for (KnowledgeChunkRow chunk : chunks) {
            String anchor = chunk.anchor == null ? "" : chunk.anchor.trim();
            String heading = chunk.headingPath == null ? "" : chunk.headingPath.trim();
            String label = !heading.isEmpty() ? heading : (!anchor.isEmpty() ? anchor
                    : "片段 " + ((chunk.ordinal == null ? 0 : chunk.ordinal) + 1));
            if (!label.equals(lastHeading)) {
                md.append("### ").append(label).append("\n\n");
                lastHeading = label;
            }
            String text = chunk.text == null ? "" : chunk.text.trim();
            if (!text.isEmpty()) {
                md.append(text).append("\n\n");
            }
            md.append("来源：").append(docName);
            if (!anchor.isEmpty()) {
                md.append("#").append(anchor);
            }
            md.append("\n\n");
            if (seenRefs.add(doc.id + "|" + anchor)) {
                refs.add(new KnowledgeApi.WikiSourceRef(doc.id, docName, anchor));
            }
        }
        if (chunks.isEmpty()) {
            md.append("（暂无分块内容）\n\n");
        }
        List<KnowledgeDocumentRow> related = new ArrayList<>();
        for (KnowledgeDocumentRow other : docs) {
            if (other.id != null && !other.id.equals(doc.id)) {
                related.add(other);
            }
        }
        if (!related.isEmpty()) {
            md.append("## 相关文档\n\n");
            for (KnowledgeDocumentRow other : related) {
                md.append("- [").append(other.name == null ? "doc-" + other.id : other.name)
                        .append("](doc-").append(other.id).append(")\n");
            }
            md.append("\n[返回知识索引](index)\n");
        }
        return md.toString().trim();
    }

    private String buildIndexPage(KnowledgeBaseRow base, List<KnowledgeDocumentRow> docs) {
        StringBuilder md = new StringBuilder();
        md.append("# ").append(base.name == null ? "知识库" : base.name).append(" · 知识索引\n\n");
        if (base.description != null && !base.description.isBlank()) {
            md.append(base.description.trim()).append("\n\n");
        }
        md.append("共 ").append(docs.size()).append(" 篇文档。\n\n");
        for (KnowledgeDocumentRow doc : docs) {
            String docName = doc.name == null ? "doc-" + doc.id : doc.name;
            md.append("## [").append(docName).append("](doc-").append(doc.id).append(")\n\n");
            if (doc.summary != null && !doc.summary.isBlank()) {
                md.append(doc.summary.replaceAll("\\s+", " ").trim()).append("\n\n");
            }
            md.append("来源：").append(docName).append("\n\n");
        }
        return md.toString().trim();
    }

    private void snapshot(KnowledgeWikiPageRow page, long actorId, Instant now) {
        KnowledgeWikiRevisionRow rev = new KnowledgeWikiRevisionRow();
        rev.workspaceId = page.workspaceId;
        rev.kbId = page.kbId;
        rev.pageId = page.id;
        rev.versionNo = version(page);
        rev.title = page.title;
        rev.contentMd = page.contentMd;
        rev.sourceRefsJson = page.sourceRefsJson == null ? "[]" : page.sourceRefsJson;
        rev.createdBy = actorId;
        rev.createdAt = now;
        revisionMapper.insert(rev);
    }

    private KnowledgeWikiPageRow requirePage(long workspaceId, KnowledgeBaseRow base, String slug) {
        String clean = slug == null ? "" : slug.trim();
        if (!SLUG.matcher(clean).matches()) {
            throw new IllegalArgumentException("Wiki 页面 slug 不合法");
        }
        return pageMapper.findBySlug(workspaceId, base.id, clean)
                .orElseThrow(() -> new NotFoundException("Wiki 页面不存在：" + clean));
    }

    private KnowledgeBaseRow requireBase(long workspaceId, String kbKey) {
        return baseMapper.findByKey(workspaceId, kbKey)
                .orElseThrow(() -> new NotFoundException("知识库不存在：" + kbKey));
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static int version(KnowledgeWikiPageRow page) {
        return page.versionNo == null || page.versionNo < 1 ? 1 : page.versionNo;
    }

    private static KnowledgeApi.WikiPageView toView(KnowledgeWikiPageRow row) {
        return new KnowledgeApi.WikiPageView(row.id == null ? 0 : row.id, row.slug == null ? "" : row.slug,
                row.title == null ? "" : row.title, row.contentMd == null ? "" : row.contentMd,
                parseRefs(row.sourceRefsJson), row.status, version(row), row.updatedAt);
    }

    private static List<KnowledgeApi.WikiSourceRef> parseRefs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<KnowledgeApi.WikiSourceRef> out = new ArrayList<>();
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node != null && node.isArray()) {
                for (JsonNode item : node) {
                    out.add(new KnowledgeApi.WikiSourceRef(item.path("documentId").asLong(0),
                            item.path("documentName").asText(""), item.path("anchor").asText("")));
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }
}
