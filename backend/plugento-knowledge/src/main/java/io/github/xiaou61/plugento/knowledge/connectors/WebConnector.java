package io.github.xiaou61.plugento.knowledge.connectors;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import tools.jackson.databind.JsonNode;

/** 网页连接器：配置 urls 数组或 sitemapUrl，逐个抓取页面正文（单页 ≤200KB、最多 50 页）。 */
public class WebConnector implements KnowledgeConnector {

    public static final String TYPE = "web";
    private static final int MAX_PAGES = 50;
    private static final int MAX_PAGE_CHARS = 200 * 1024;
    private static final Pattern LOC = Pattern.compile("<loc>([^<]+)</loc>", Pattern.CASE_INSENSITIVE);

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void validate(String configJson, Map<String, String> secrets) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        List<String> urls = configuredUrls(config);
        String sitemap = config.path("sitemapUrl").asText("").trim();
        if (urls.isEmpty() && sitemap.isEmpty()) {
            throw new IllegalArgumentException("网页连接器需要 urls 数组或 sitemapUrl");
        }
        if (urls.size() > MAX_PAGES) {
            throw new IllegalArgumentException("网页连接器 urls 最多 " + MAX_PAGES + " 条");
        }
        for (String url : urls) {
            HttpSupport.requireHttpUrl(url, "网页连接器 urls 仅支持 http/https");
        }
        if (!sitemap.isEmpty()) {
            HttpSupport.requireHttpUrl(sitemap, "sitemapUrl 仅支持 http/https");
        }
    }

    @Override
    public Batch fetch(String configJson, Map<String, String> secrets, String cursorJson) {
        JsonNode config = HttpSupport.parseConfig(configJson);
        validate(configJson, secrets);
        Set<String> targets = new LinkedHashSet<>(configuredUrls(config));
        String sitemap = config.path("sitemapUrl").asText("").trim();
        if (!sitemap.isEmpty() && targets.size() < MAX_PAGES) {
            String xml = HttpSupport.getText(URI.create(sitemap), Map.of(), "拉取 sitemap", 15);
            Matcher matcher = LOC.matcher(xml);
            while (matcher.find() && targets.size() < MAX_PAGES) {
                String loc = matcher.group(1).trim();
                if (loc.startsWith("http://") || loc.startsWith("https://")) {
                    targets.add(loc);
                }
            }
        }
        List<Doc> docs = new ArrayList<>();
        int failed = 0;
        for (String url : targets) {
            try {
                String html = HttpSupport.getText(URI.create(url), Map.of(), "抓取网页", 15);
                if (html.length() > MAX_PAGE_CHARS) {
                    html = html.substring(0, MAX_PAGE_CHARS);
                }
                org.jsoup.nodes.Document page = Jsoup.parse(html);
                String title = page.title().trim();
                if (title.isEmpty()) {
                    title = page.selectFirst("h1") != null ? page.selectFirst("h1").text().trim() : url;
                }
                String text = HttpSupport.htmlToText(page.body() == null ? "" : page.body().html());
                if (text.isBlank()) {
                    continue;
                }
                docs.add(new Doc(title, text, url, url));
            } catch (RuntimeException e) {
                failed++;
            }
        }
        return new Batch(docs, failed == 0, null);
    }

    private static List<String> configuredUrls(JsonNode config) {
        List<String> urls = new ArrayList<>();
        JsonNode nodes = config.path("urls");
        if (nodes.isArray()) {
            for (JsonNode node : nodes) {
                String url = node.asText("").trim();
                if (!url.isEmpty()) {
                    urls.add(url);
                }
            }
        }
        return urls;
    }
}
