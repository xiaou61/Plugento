package io.github.xiaou61.plugento.codesandbox.tools;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.codesandbox.config.CodeSandboxProperties;
import io.github.xiaou61.plugento.codesandbox.runtime.CodeSandboxRuntime;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CodeSandboxToolProviderTest {

    private static final CodeSandboxProperties PROPS =
            new CodeSandboxProperties(false, "docker", "python:3.12-slim", "none", 10, 60, 20000);

    private static PlatformSettingsApi settings(boolean enabled) {
        return new PlatformSettingsApi() {
            @Override
            public boolean isFeatureEnabled(long workspaceId, String moduleId) {
                return enabled && "code-sandbox".equals(moduleId);
            }

            @Override
            public boolean getBoolean(long workspaceId, String key) {
                throw new UnsupportedOperationException();
            }

            @Override
            public int getInt(long workspaceId, String key) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Map<String, Object> effectiveValues(long workspaceId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SettingsView getSettings(long workspaceId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SettingsView updateSettings(long workspaceId, Map<String, Object> values) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SettingsView resetSettings(long workspaceId, List<String> keys) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static final class RecordingRuntime implements CodeSandboxRuntime {
        CodeSandboxRuntime.ExecutionRequest last;
        CodeSandboxRuntime.ExecutionResult result = new ExecutionResult("ok\n", "", null, null, false, false, false);
        RuntimeException failure;

        @Override
        public CodeSandboxRuntime.ExecutionResult execute(CodeSandboxRuntime.ExecutionRequest request) {
            this.last = request;
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }

    private static ToolInvocationContext ctx() {
        return new ToolInvocationContext(11L, 22L, 33L, "call-1");
    }

    @Test
    @DisplayName("模块元数据与工具描述：非只读、不占插件授权、受 features.code-sandbox 控制")
    void metadataAndDescriptor() {
        RecordingRuntime runtime = new RecordingRuntime();
        CodeSandboxToolProvider provider = new CodeSandboxToolProvider(settings(true), runtime, PROPS);
        assertThat(provider.extensionId()).isEqualTo("code-sandbox");
        assertThat(provider.trustLevel()).isEqualTo(TrustLevel.BUILTIN);
        assertThat(provider.requiresPluginGrant()).isFalse();
        assertThat(provider.available(1L)).isTrue();
        assertThat(new CodeSandboxToolProvider(settings(false), runtime, PROPS).available(1L)).isFalse();

        List<ToolDescriptor> tools = provider.listTools();
        assertThat(tools).hasSize(1);
        ToolDescriptor descriptor = tools.get(0);
        assertThat(descriptor.name()).isEqualTo("python_run");
        assertThat(descriptor.readOnly()).isFalse();
        assertThat(descriptor.destructive()).isFalse();
        assertThat(descriptor.inputSchemaJson()).contains("\"code\"", "\"maximum\":60", "timeoutSeconds");
    }

    @Test
    @DisplayName("模块未启用或缺少 Run 上下文时拒绝执行")
    void rejectsWhenDisabledOrNoContext() {
        RecordingRuntime runtime = new RecordingRuntime();
        CodeSandboxToolProvider disabled = new CodeSandboxToolProvider(settings(false), runtime, PROPS);
        ToolResult result = disabled.invoke("python_run", "{\"code\":\"print(1)\"}", ctx());
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("未启用");
        assertThat(runtime.last).isNull();

        CodeSandboxToolProvider enabled = new CodeSandboxToolProvider(settings(true), runtime, PROPS);
        assertThat(enabled.invoke("python_run", "{\"code\":\"print(1)\"}").error()).isTrue();
        assertThat(enabled.invoke("other_tool", "{\"code\":\"print(1)\"}", ctx()).error()).isTrue();
        assertThat(runtime.last).isNull();
    }

    @Test
    @DisplayName("成功执行：透传 Run 与超时参数、合并输出、截断提示")
    void formatsSuccessfulResultAndClampsTimeout() {
        RecordingRuntime runtime = new RecordingRuntime();
        runtime.result = new CodeSandboxRuntime.ExecutionResult("hello\n", "warn\n", null, null, false, true, false);
        CodeSandboxToolProvider provider = new CodeSandboxToolProvider(settings(true), runtime, PROPS);

        ToolResult result = provider.invoke("python_run",
                "{\"code\":\"print('hello')\",\"timeoutSeconds\":999}", ctx());
        assertThat(result.error()).isFalse();
        assertThat(runtime.last.workspaceId()).isEqualTo(11L);
        assertThat(runtime.last.sessionId()).isEqualTo(22L);
        assertThat(runtime.last.runId()).isEqualTo(33L);
        assertThat(runtime.last.timeoutSeconds()).isEqualTo(60);
        assertThat(runtime.last.maxOutputChars()).isEqualTo(20000);
        assertThat(result.content()).contains("stdout:\nhello", "stderr:\nwarn", "stdout 已截断");

        runtime.result = new CodeSandboxRuntime.ExecutionResult("", "", null, null, false, false, false);
        ToolResult empty = provider.invoke("python_run", "{\"code\":\"pass\"}", ctx());
        assertThat(empty.content()).isEqualTo("(无输出)");
        assertThat(runtime.last.timeoutSeconds()).isEqualTo(10);
    }

    @Test
    @DisplayName("代码异常与超时映射为工具错误；参数非法与运行时异常返回可读错误")
    void mapsErrorsAndTimeouts() {
        RecordingRuntime runtime = new RecordingRuntime();
        CodeSandboxToolProvider provider = new CodeSandboxToolProvider(settings(true), runtime, PROPS);

        runtime.result = new CodeSandboxRuntime.ExecutionResult("before\n", "", "ZeroDivisionError", "division by zero",
                false, false, false);
        ToolResult failed = provider.invoke("python_run", "{\"code\":\"1/0\"}", ctx());
        assertThat(failed.error()).isTrue();
        assertThat(failed.content()).contains("stdout:\nbefore", "error: ZeroDivisionError: division by zero");

        runtime.result = new CodeSandboxRuntime.ExecutionResult("", "", "TimeoutError", "代码执行超时（5 秒）", true, false, false);
        ToolResult timedOut = provider.invoke("python_run", "{\"code\":\"while True: pass\",\"timeoutSeconds\":5}", ctx());
        assertThat(timedOut.error()).isTrue();
        assertThat(timedOut.content()).contains("代码执行超时（5 秒）");

        assertThat(provider.invoke("python_run", "{}", ctx()).content()).contains("code 不能为空");
        ToolResult badJson = provider.invoke("python_run", "not-json", ctx());
        assertThat(badJson.error()).isTrue();
        assertThat(badJson.content()).contains("代码执行失败");
        assertThat(provider.invoke("python_run", "{\"code\":\"" + "x".repeat(20001) + "\"}", ctx()).content())
                .contains("代码过长");

        runtime.failure = new IllegalStateException("docker not found");
        ToolResult runtimeError = provider.invoke("python_run", "{\"code\":\"print(1)\"}", ctx());
        assertThat(runtimeError.error()).isTrue();
        assertThat(runtimeError.content()).contains("代码执行失败：docker not found");
    }
}
