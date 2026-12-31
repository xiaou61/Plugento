package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MCP Registry 发现（只读，管理端）：关键词浏览官方 MCP Registry 条目（经 BFF 防 SSRF / 限流 / 降级），
 * 以及生成 Plugento 知识库 MCP 端点的 Server Card（ADR-0102）。登记仍由管理员在 MCP 网关表单确认并补凭据。
 */
@RestController
@RequestMapping("/api/v1/admin/mcp-registry")
public class McpRegistryController {

    private final McpRegistryService registryService;

    public McpRegistryController(McpRegistryService registryService) {
        this.registryService = registryService;
    }

    @GetMapping("/search")
    public McpRegistryService.RegistrySearchResult search(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "cursor", required = false) String cursor) {
        return registryService.search(user.userId(), q, limit == null ? 20 : limit, cursor);
    }

    @GetMapping("/server-card")
    public Map<String, Object> serverCard(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            HttpServletRequest request) {
        return registryService.serverCard(requestBaseUrl(request));
    }

    private static String requestBaseUrl(HttpServletRequest request) {
        String scheme = request.getScheme() == null || request.getScheme().isBlank() ? "http" : request.getScheme();
        String host = request.getHeader("Host");
        if (host == null || host.isBlank()) {
            host = request.getServerName() + ":" + request.getServerPort();
        }
        return scheme + "://" + host;
    }
}
