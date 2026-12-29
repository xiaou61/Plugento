package io.github.xiaou61.plugento.knowledge;

import io.github.xiaou61.plugento.knowledge.connectors.ConfluenceConnector;
import io.github.xiaou61.plugento.knowledge.connectors.FeishuDocxConnector;
import io.github.xiaou61.plugento.knowledge.connectors.HttpJsonConnector;
import io.github.xiaou61.plugento.knowledge.connectors.KnowledgeConnector;
import io.github.xiaou61.plugento.knowledge.connectors.WebConnector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 企业文档源连接器门面：内置 http-json、confluence、feishu-docx、web 四种连接器（SPI 见
 * {@link KnowledgeConnector}），凭据以 Map 传入不落日志。
 */
@Component
public class DocumentSourceConnector {

    public record SourceDoc(String title, String content) {}

    /** 带来源身份与链接的拉取结果。 */
    public record Batch(List<FetchedDoc> docs, boolean fullScan, String nextCursor) {}

    public record FetchedDoc(String title, String content, String externalId, String sourceUrl) {}

    public static final String TYPE_HTTP_JSON = HttpJsonConnector.TYPE;
    public static final String TYPE_CONFLUENCE = ConfluenceConnector.TYPE;
    public static final String TYPE_FEISHU_DOCX = FeishuDocxConnector.TYPE;
    public static final String TYPE_WEB = WebConnector.TYPE;
    public static final Set<String> SUPPORTED_TYPES = Set.of(TYPE_HTTP_JSON, TYPE_CONFLUENCE, TYPE_FEISHU_DOCX,
            TYPE_WEB);

    private static final Map<String, KnowledgeConnector> REGISTRY = buildRegistry();

    private static Map<String, KnowledgeConnector> buildRegistry() {
        Map<String, KnowledgeConnector> map = new LinkedHashMap<>();
        for (KnowledgeConnector connector : List.of(new HttpJsonConnector(), new ConfluenceConnector(),
                new FeishuDocxConnector(), new WebConnector())) {
            map.put(connector.type(), connector);
        }
        return Collections.unmodifiableMap(map);
    }

    public static String normalizeType(String connectorType) {
        String type = connectorType == null || connectorType.isBlank()
                ? TYPE_HTTP_JSON : connectorType.trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_TYPES.contains(type)) {
            throw new IllegalArgumentException("不支持的文档源连接器：" + connectorType
                    + "（支持 http-json / confluence / feishu-docx / web）");
        }
        return type;
    }

    public static void validate(String connectorType, String configJson, Map<String, String> secrets) {
        REGISTRY.get(normalizeType(connectorType)).validate(configJson, secrets);
    }

    /** 兼容旧调用：只返回标题与正文。 */
    public List<SourceDoc> fetch(String connectorType, String configJson, Map<String, String> secrets) {
        List<SourceDoc> out = new ArrayList<>();
        for (FetchedDoc doc : fetchBatch(connectorType, configJson, secrets, null).docs()) {
            out.add(new SourceDoc(doc.title(), doc.content()));
        }
        return out;
    }

    public Batch fetchBatch(String connectorType, String configJson, Map<String, String> secrets, String cursorJson) {
        String type = normalizeType(connectorType);
        KnowledgeConnector.Batch batch = REGISTRY.get(type).fetch(configJson, secrets == null ? Map.of() : secrets,
                cursorJson);
        List<FetchedDoc> docs = new ArrayList<>();
        for (KnowledgeConnector.Doc doc : batch.docs()) {
            docs.add(new FetchedDoc(doc.title(), doc.content(), doc.externalId(), doc.sourceUrl()));
        }
        return new Batch(docs, batch.fullScan(), batch.nextCursor());
    }

    static String htmlToText(String html) {
        return io.github.xiaou61.plugento.knowledge.connectors.HttpSupport.htmlToText(html);
    }
}
