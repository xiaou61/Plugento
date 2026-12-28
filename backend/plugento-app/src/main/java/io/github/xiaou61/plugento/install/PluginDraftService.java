package io.github.xiaou61.plugento.install;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.admin.ExtensionInstallApi;
import io.github.xiaou61.plugento.kernel.api.admin.ExtensionView;
import io.github.xiaou61.plugento.kernel.api.admin.PluginDraftApi;
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/** 受控模板生成 Python MCP stdio 工具插件草稿；生成的 zip 走 ExtensionInstallApi.installZip 校验与安装。 */
@Service
public class PluginDraftService implements PluginDraftApi {

    private static final Pattern PLUGIN_ID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");
    private static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_-]{0,63}$");
    private static final String DEFAULT_SCHEMA = "{\"type\":\"object\",\"properties\":{\"input\":{\"type\":\"string\",\"description\":\"输入内容\"}}}";

    private final ExtensionInstallApi installApi;
    private final ExtensionManager extensionManager;

    public PluginDraftService(ExtensionInstallApi installApi, ExtensionManager extensionManager) {
        this.installApi = installApi;
        this.extensionManager = extensionManager;
    }

    @Override
    public DraftPreview preview(long workspaceId, DraftInput input) {
        Generated generated = generate(workspaceId, input);
        return new DraftPreview(generated.id, generated.manifestJson, generated.serverPy, generated.readme);
    }

    @Override
    public ExtensionView install(long workspaceId, DraftInput input) {
        Generated generated = generate(workspaceId, input);
        try {
            byte[] zip = zip(generated);
            ExtensionView view = installApi.installZip(workspaceId, generated.id + ".zip", zip);
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("extensionId", generated.id);
            after.put("toolName", generated.toolName);
            after.put("source", "template-draft");
            AuditChanges.record(null, after);
            return view;
        } catch (IOException e) {
            throw new IllegalStateException("生成插件草稿包失败：" + e.getMessage(), e);
        }
    }

    private record Generated(String id, String toolName, String manifestJson, String serverPy, String readme) {}

    private Generated generate(long workspaceId, DraftInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String id = input.id() == null ? "" : input.id().trim();
        if (!PLUGIN_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("插件 id 仅支持小写字母、数字和连字符（1~64 位）");
        }
        if (extensionManager.find(id).isPresent()) {
            throw new IllegalArgumentException("插件 id 已存在：" + id);
        }
        String name = requireText(input.name(), "name", 100);
        String description = trim(input.description(), 500);
        String version = input.version() == null || input.version().isBlank() ? "0.1.0" : input.version().trim();
        if (!version.matches("^[0-9A-Za-z][0-9A-Za-z._-]{0,31}$")) {
            throw new IllegalArgumentException("version 格式不合法");
        }
        String trustLevel = input.trustLevel() == null || input.trustLevel().isBlank()
                ? "community" : input.trustLevel().trim().toLowerCase(Locale.ROOT);
        if (!List.of("community", "verified").contains(trustLevel)) {
            throw new IllegalArgumentException("trustLevel 仅支持 community 或 verified");
        }
        String toolName = input.toolName() == null ? "" : input.toolName().trim();
        if (!TOOL_NAME.matcher(toolName).matches()) {
            throw new IllegalArgumentException("toolName 仅支持字母、数字、下划线和连字符（1~64 位，不能以数字开头）");
        }
        String toolDescription = requireText(input.toolDescription(), "toolDescription", 500);
        String schema = input.inputSchema() == null || input.inputSchema().isBlank()
                ? DEFAULT_SCHEMA : input.inputSchema().trim();
        validateSchema(schema);
        String responseTemplate = input.responseTemplate() == null || input.responseTemplate().isBlank()
                ? "已收到：{input}" : input.responseTemplate().trim();
        if (responseTemplate.length() > 2000) {
            throw new IllegalArgumentException("responseTemplate 不能超过 2000 字符");
        }
        boolean readOnly = Boolean.TRUE.equals(input.readOnly());

        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("type", "stdio");
        runtime.put("command", List.of("python3", "server.py"));
        runtime.put("cwd", ".");
        runtime.put("timeoutSeconds", 60);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("apiVersion", "plugento/v1");
        manifest.put("id", id);
        manifest.put("name", name);
        manifest.put("version", version);
        manifest.put("kind", "tool-plugin");
        manifest.put("contractVersion", "tools/v1");
        manifest.put("description", description);
        manifest.put("trustLevel", trustLevel);
        manifest.put("runtime", runtime);
        manifest.put("skills", List.of());
        String manifestJson = Json.stringify(manifest);
        // 生成 zip 后由 installZip 使用宿主同一份清单校验器校验（preview 只做输入白名单校验）
        String serverPy = renderServerPy(id, toolName, toolDescription, schema, responseTemplate, readOnly);
        String readme = "# " + name + "\n\n" + (description.isEmpty() ? "由 Plugento 插件草稿生成器生成。" : description)
                + "\n\n- 工具：`" + toolName + "`（`" + id + "__" + toolName + "`）\n- 可信等级：" + trustLevel
                + "\n- 由受控模板生成；请先人工检查 server.py 再启用。\n";
        return new Generated(id, toolName, manifestJson, serverPy, readme);
    }

    private static void validateSchema(String schema) {
        try {
            JsonNode node = Json.mapper().readTree(schema);
            if (node == null || !node.isObject() || !"object".equals(node.path("type").asText(""))) {
                throw new IllegalArgumentException("inputSchema 必须是 type=object 的 JSON Schema");
            }
            JsonNode props = node.path("properties");
            if (props != null && !props.isNull() && !props.isObject()) {
                throw new IllegalArgumentException("inputSchema.properties 必须是对象");
            }
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("inputSchema 不是合法 JSON");
        }
    }

    private static byte[] zip(Generated generated) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Map<String, String> files = new LinkedHashMap<>();
        files.put("plugin.json", generated.manifestJson + "\n");
        files.put("server.py", generated.serverPy);
        files.put("README.md", generated.readme);
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static String renderServerPy(String id, String toolName, String toolDescription, String schema,
            String template, boolean readOnly) {
        String qid = Json.stringify(id);
        String qtool = Json.stringify(toolName);
        String qdesc = Json.stringify(toolDescription);
        String qschema = Json.stringify(schema);
        String qtemplate = Json.stringify(template);
        String readonly = readOnly ? "True" : "False";
        return "#!/usr/bin/env python3\n"
                + "# Generated by Plugento plugin draft template. Review before enabling.\n"
                + "import json, sys\n\n"
                + "PLUGIN_ID = " + qid + "\n"
                + "TOOL_NAME = " + qtool + "\n"
                + "TOOL_DESCRIPTION = " + qdesc + "\n"
                + "SCHEMA = json.loads(" + qschema + ")\n"
                + "TEMPLATE = " + qtemplate + "\n"
                + "READ_ONLY = " + readonly + "\n\n"
                + "def render(args):\n"
                + "    text = TEMPLATE\n"
                + "    for key, value in (args or {}).items():\n"
                + "        text = text.replace('{' + str(key) + '}', str(value))\n"
                + "    return text\n\n"
                + "def reply(req_id, result):\n"
                + "    sys.stdout.write(json.dumps({'jsonrpc': '2.0', 'id': req_id, 'result': result}, ensure_ascii=False) + '\\n')\n"
                + "    sys.stdout.flush()\n\n"
                + "def handle(req):\n"
                + "    method = req.get('method')\n"
                + "    req_id = req.get('id')\n"
                + "    params = req.get('params') or {}\n"
                + "    if method == 'initialize':\n"
                + "        return {'protocolVersion': params.get('protocolVersion') or '2024-11-05', 'capabilities': {'tools': {}}, 'serverInfo': {'name': PLUGIN_ID, 'version': '0.1.0'}}\n"
                + "    if method == 'notifications/initialized':\n"
                + "        return None\n"
                + "    if method == 'ping':\n"
                + "        return {}\n"
                + "    if method == 'tools/list':\n"
                + "        return {'tools': [{'name': TOOL_NAME, 'description': TOOL_DESCRIPTION, 'inputSchema': SCHEMA, 'annotations': {'readOnlyHint': READ_ONLY, 'destructiveHint': False if READ_ONLY else True}}]}\n"
                + "    if method == 'tools/call':\n"
                + "        if params.get('name') != TOOL_NAME:\n"
                + "            return {'content': [{'type': 'text', 'text': '未知工具：%s' % params.get('name')}], 'isError': True}\n"
                + "        try:\n"
                + "            return {'content': [{'type': 'text', 'text': render(params.get('arguments') or {})}], 'isError': False}\n"
                + "        except Exception as exc:\n"
                + "            return {'content': [{'type': 'text', 'text': '工具执行失败：%s' % exc}], 'isError': True}\n"
                + "    if req_id is None:\n"
                + "        return None\n"
                + "    return {'error': {'code': -32601, 'message': 'Method not found: %s' % method}}\n\n"
                + "for line in sys.stdin:\n"
                + "    line = line.strip()\n"
                + "    if not line:\n"
                + "        continue\n"
                + "    try:\n"
                + "        request = json.loads(line)\n"
                + "    except Exception:\n"
                + "        continue\n"
                + "    if not isinstance(request, dict):\n"
                + "        continue\n"
                + "    response = handle(request)\n"
                + "    if response is None:\n"
                + "        continue\n"
                + "    if 'error' in response:\n"
                + "        sys.stdout.write(json.dumps({'jsonrpc': '2.0', 'id': request.get('id'), 'error': response['error']}, ensure_ascii=False) + '\\n')\n"
                + "        sys.stdout.flush()\n"
                + "    else:\n"
                + "        reply(request.get('id'), response)\n";
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能为空且不超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static String trim(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }
}
