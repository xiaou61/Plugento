package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * 网页嵌入公开端点（ADR-0085，免登录，AuthFilter 白名单）：
 * config / widget.js / page / messages；按 allowedOrigins + 同源校验 Origin/Referer（不通过 403）。
 */
@RestController
@RequestMapping("/api/v1/public/embed/{publicKey}")
public class EmbedPublicController {

    static final int MAX_BODY_BYTES = 64 * 1024;
    private static final MediaType JAVASCRIPT = MediaType.parseMediaType("application/javascript;charset=UTF-8");
    private static final MediaType HTML = MediaType.parseMediaType("text/html;charset=UTF-8");

    public record PublicConfig(String publicKey, String title) {}

    private final EmbedAppService embedAppService;
    private final EmbedChatService embedChatService;

    public EmbedPublicController(EmbedAppService embedAppService, EmbedChatService embedChatService) {
        this.embedAppService = embedAppService;
        this.embedChatService = embedChatService;
    }

    @RequestMapping(value = "/**", method = RequestMethod.OPTIONS)
    public ResponseEntity<Void> preflight(@PathVariable String publicKey, HttpServletRequest request) {
        EmbedAppService.PublicEmbedApp app = embedAppService.requirePublic(publicKey);
        String origin = checkOrigin(app, request);
        HttpHeaders headers = corsHeaders(origin);
        headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET, POST, OPTIONS");
        headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, "Content-Type");
        headers.set(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600");
        return new ResponseEntity<>(headers, HttpStatus.NO_CONTENT);
    }

    @GetMapping("/config")
    public ResponseEntity<PublicConfig> config(@PathVariable String publicKey, HttpServletRequest request) {
        EmbedAppService.PublicEmbedApp app = embedAppService.requirePublic(publicKey);
        String origin = checkOrigin(app, request);
        HttpHeaders headers = corsHeaders(origin);
        headers.setCacheControl(CacheControl.noStore());
        return ResponseEntity.ok().headers(headers).body(new PublicConfig(app.publicKey(), app.title()));
    }

    @GetMapping(value = "/widget.js", produces = "application/javascript;charset=UTF-8")
    public ResponseEntity<String> widgetJs(@PathVariable String publicKey, HttpServletRequest request) {
        EmbedAppService.PublicEmbedApp app = embedAppService.requirePublic(publicKey);
        String origin = checkOrigin(app, request);
        HttpHeaders headers = corsHeaders(origin);
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");
        String script = widgetScript(app.publicKey(), app.title());
        return ResponseEntity.ok().headers(headers).contentType(JAVASCRIPT).body(script);
    }

    @GetMapping(value = "/page", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> page(@PathVariable String publicKey, HttpServletRequest request) {
        EmbedAppService.PublicEmbedApp app = embedAppService.requirePublic(publicKey);
        String origin = checkOrigin(app, request);
        HttpHeaders headers = corsHeaders(origin);
        headers.setCacheControl(CacheControl.noStore());
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "SAMEORIGIN");
        headers.set("Content-Security-Policy",
                "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors *");
        return ResponseEntity.ok().headers(headers).contentType(HTML).body(pageHtml(app.publicKey(), app.title()));
    }

    @PostMapping("/messages")
    public ResponseEntity<EmbedChatService.EmbedReply> messages(@PathVariable String publicKey,
            HttpServletRequest request) throws IOException {
        EmbedAppService.PublicEmbedApp app = embedAppService.requirePublic(publicKey);
        String origin = checkOrigin(app, request);
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("请求体过大（上限 64KB）");
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("请求体过大（上限 64KB）");
        }
        Map<String, Object> fields = parseBody(bytes);
        String visitorId = fields.get("visitorId") == null ? null : String.valueOf(fields.get("visitorId"));
        String message = fields.get("message") == null ? null : String.valueOf(fields.get("message"));
        EmbedChatService.EmbedReply reply = embedChatService.send(app, visitorId, message);
        HttpHeaders headers = corsHeaders(origin);
        headers.setCacheControl(CacheControl.noStore());
        return ResponseEntity.ok().headers(headers).body(reply);
    }

    private String checkOrigin(EmbedAppService.PublicEmbedApp app, HttpServletRequest request) {
        List<String> allowed = app.allowedOrigins();
        String authority = requestAuthority(request);
        String origin = trim(request.getHeader("Origin"));
        if (!origin.isEmpty()) {
            if (!EmbedOriginPolicy.isAllowed(origin, allowed, authority)) {
                throw new AccessDeniedException("来源不被允许");
            }
            return origin;
        }
        String referer = trim(request.getHeader("Referer"));
        if (!referer.isEmpty()) {
            String refererOrigin = EmbedOriginPolicy.originOfUrl(referer);
            if (refererOrigin == null || !EmbedOriginPolicy.isAllowed(refererOrigin, allowed, authority)) {
                throw new AccessDeniedException("来源不被允许");
            }
        }
        return null;
    }

    private static String requestAuthority(HttpServletRequest request) {
        String host = trim(request.getHeader("X-Forwarded-Host"));
        if (host.isEmpty()) {
            host = trim(request.getHeader("Host"));
        }
        return host;
    }

    private static HttpHeaders corsHeaders(String origin) {
        HttpHeaders headers = new HttpHeaders();
        if (origin != null && !origin.isEmpty()) {
            headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin);
            headers.add(HttpHeaders.VARY, "Origin");
        }
        return headers;
    }

    private static Map<String, Object> parseBody(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(bytes, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Map<String, Object> out = new LinkedHashMap<>();
                map.forEach((key, value) -> out.put(String.valueOf(key), value));
                return out;
            }
            throw new IllegalArgumentException("请求体必须是 JSON 对象");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("请求体不是合法 JSON");
        }
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String htmlEscape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    static String widgetScript(String publicKey, String title) {
        String template = """
                (function () {
                  var KEY = __KEY__;
                  var TITLE = __TITLE__;
                  window.__plugentoEmbedLoaded = window.__plugentoEmbedLoaded || {};
                  if (window.__plugentoEmbedLoaded[KEY]) return;
                  window.__plugentoEmbedLoaded[KEY] = true;
                  var script = document.currentScript;
                  var origin = location.origin;
                  try {
                    if (script && script.src) origin = new URL(script.src, location.href).origin;
                  } catch (e) {}
                  var base = origin + "/api/v1/public/embed/" + encodeURIComponent(KEY);
                  var BTN_ID = "plugento-embed-btn-" + KEY;
                  function mount() {
                    if (document.getElementById(BTN_ID)) return;
                    var btn = document.createElement("button");
                    btn.id = BTN_ID;
                    btn.type = "button";
                    btn.title = TITLE;
                    btn.setAttribute("aria-label", TITLE);
                    btn.setAttribute("aria-expanded", "false");
                    btn.textContent = "\\uD83D\\uDCAC";
                    btn.style.cssText = "position:fixed;right:20px;bottom:20px;z-index:2147483001;width:56px;height:56px;border-radius:50%;border:none;background:#1677ff;color:#fff;font-size:24px;line-height:1;cursor:pointer;box-shadow:0 6px 20px rgba(22,119,255,.35);";
                    var frame = null;
                    var open = false;
                    btn.addEventListener("click", function () {
                      if (!frame) {
                        frame = document.createElement("iframe");
                        frame.id = "plugento-embed-frame-" + KEY;
                        frame.title = TITLE;
                        frame.src = base + "/page";
                        frame.allow = "clipboard-write";
                        frame.style.cssText = "position:fixed;right:20px;bottom:88px;z-index:2147483000;width:380px;height:560px;max-width:calc(100vw - 32px);max-height:calc(100vh - 120px);border:none;border-radius:16px;background:#fff;box-shadow:0 12px 40px rgba(0,0,0,.18);display:none;";
                        document.body.appendChild(frame);
                      }
                      open = !open;
                      frame.style.display = open ? "block" : "none";
                      btn.textContent = open ? "\\u00D7" : "\\uD83D\\uDCAC";
                      btn.setAttribute("aria-expanded", open ? "true" : "false");
                    });
                    document.body.appendChild(btn);
                  }
                  if (document.body) mount();
                  else document.addEventListener("DOMContentLoaded", mount);
                })();
                """;
        return template.replace("__KEY__", Utils.stringify(publicKey))
                .replace("__TITLE__", Utils.stringify(title == null ? "" : title));
    }

    static String pageHtml(String publicKey, String title) {
        String safeTitle = htmlEscape(title == null ? "" : title);
        String titleJson = Utils.stringify(title == null ? "" : title);
        String keyJson = Utils.stringify(publicKey);
        String template = """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <title>__SAFE_TITLE__</title>
                  <style>
                    * { box-sizing: border-box; }
                    html, body { height: 100%; margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif; background: #f7f9fc; color: #1f2937; }
                    body { display: flex; flex-direction: column; }
                    header { padding: 12px 16px; background: #fff; border-bottom: 1px solid #e5eaf2; font-weight: 600; color: #0f172a; }
                    #messages { flex: 1; overflow-y: auto; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
                    .msg { display: flex; }
                    .msg.user { justify-content: flex-end; }
                    .bubble { max-width: 82%; padding: 9px 12px; border-radius: 12px; font-size: 14px; line-height: 1.55; white-space: pre-wrap; word-break: break-word; }
                    .assistant .bubble { background: #fff; border: 1px solid #e5eaf2; }
                    .user .bubble { background: #1677ff; color: #fff; }
                    .error .bubble { background: #fff2f0; border: 1px solid #ffccc7; color: #cf1322; }
                    #chat-form { display: flex; gap: 8px; padding: 10px 12px; background: #fff; border-top: 1px solid #e5eaf2; }
                    #chat-input { flex: 1; min-width: 0; border: 1px solid #d6deea; border-radius: 10px; padding: 9px 11px; font-size: 14px; outline: none; }
                    #chat-input:focus { border-color: #1677ff; }
                    #chat-send { border: none; border-radius: 10px; background: #1677ff; color: #fff; padding: 9px 14px; font-size: 14px; cursor: pointer; }
                    #chat-send:disabled { opacity: .6; cursor: default; }
                  </style>
                </head>
                <body>
                  <header>__SAFE_TITLE__</header>
                  <div id="messages" aria-live="polite"></div>
                  <form id="chat-form" autocomplete="off">
                    <input id="chat-input" maxlength="4000" placeholder="输入你的问题…" aria-label="输入消息">
                    <button id="chat-send" type="submit">发送</button>
                  </form>
                  <script>
                    (function () {
                      var KEY = __KEY_JSON__;
                      var TITLE = __TITLE_JSON__;
                      var base = location.pathname.replace(/\\/page\\/?$/, "");
                      var storageKey = "plugento-embed-visitor-" + KEY;
                      var visitorId = null;
                      try { visitorId = localStorage.getItem(storageKey); } catch (e) {}
                      if (!visitorId) {
                        visitorId = "v_" + Math.random().toString(36).slice(2, 12) + Date.now().toString(36).slice(-6);
                        try { localStorage.setItem(storageKey, visitorId); } catch (e) {}
                      }
                      var list = document.getElementById("messages");
                      var form = document.getElementById("chat-form");
                      var input = document.getElementById("chat-input");
                      var send = document.getElementById("chat-send");
                      function add(role, text) {
                        var row = document.createElement("div");
                        row.className = "msg " + role;
                        var bubble = document.createElement("div");
                        bubble.className = "bubble";
                        bubble.textContent = text;
                        row.appendChild(bubble);
                        list.appendChild(row);
                        list.scrollTop = list.scrollHeight;
                      }
                      add("assistant", "你好，我是" + TITLE + "，请问有什么可以帮你？");
                      form.addEventListener("submit", function (event) {
                        event.preventDefault();
                        var text = (input.value || "").trim();
                        if (!text || send.disabled) return;
                        add("user", text);
                        input.value = "";
                        send.disabled = true;
                        send.textContent = "发送中…";
                        fetch(base + "/messages", {
                          method: "POST",
                          headers: { "Content-Type": "application/json" },
                          body: JSON.stringify({ visitorId: visitorId, message: text })
                        }).then(function (resp) {
                          return resp.json().catch(function () { return {}; }).then(function (data) {
                            if (!resp.ok) throw new Error(data.error || ("请求失败（HTTP " + resp.status + "）"));
                            add("assistant", data.reply || "");
                          });
                        }).catch(function (err) {
                          add("error", err && err.message ? err.message : "发送失败，请稍后重试");
                        }).finally(function () {
                          send.disabled = false;
                          send.textContent = "发送";
                        });
                      });
                    })();
                  </script>
                </body>
                </html>
                """;
        return template.replace("__SAFE_TITLE__", safeTitle)
                .replace("__KEY_JSON__", keyJson)
                .replace("__TITLE_JSON__", titleJson);
    }
}
