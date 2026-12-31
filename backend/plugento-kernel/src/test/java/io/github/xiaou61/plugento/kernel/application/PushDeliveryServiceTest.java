package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryMapper;
import io.github.xiaou61.plugento.kernel.persistence.PushDeliveryRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PushDeliveryServiceTest {

    private static final class InMemoryMapper implements PushDeliveryMapper {
        final Map<Long, PushDeliveryRow> rows = new LinkedHashMap<>();
        long nextId = 1;

        @Override
        public int insert(PushDeliveryRow row) {
            row.id = nextId++;
            rows.put(row.id, row);
            return 1;
        }

        @Override
        public List<PushDeliveryRow> list(long workspaceId, String status, String sourceType, Long sourceId,
                int limit, long offset) {
            return new ArrayList<>(rows.values());
        }

        @Override
        public Optional<PushDeliveryRow> find(long id, long workspaceId) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public List<PushDeliveryRow> listRecent(long workspaceId, int limit) {
            return new ArrayList<>(rows.values());
        }

        @Override
        public long count(long workspaceId, String status, String sourceType, Long sourceId) {
            return rows.size();
        }

        @Override
        public int update(PushDeliveryRow row) {
            rows.put(row.id, row);
            return 1;
        }
    }

    @Test
    @DisplayName("邮件通道：注入假发送器成功投递 SUCCESS，失败记录 FAILED 与 lastError")
    void deliversEmailWithInjectedSender() {
        InMemoryMapper mapper = new InMemoryMapper();
        List<String> sent = new ArrayList<>();
        AtomicInteger failures = new AtomicInteger(1);
        EmailSender sender = (to, subject, text) -> {
            if (failures.getAndUpdate(v -> v > 0 ? v - 1 : 0) > 0) {
                throw new IllegalStateException("smtp down");
            }
            sent.add(to + "|" + subject + "|" + text);
        };
        PushDeliveryService service = new PushDeliveryService(mapper, null, null, sender, 2, 0);
        PushDeliveryApi.PushDeliveryView retried = service.deliver(1L, "manual", null, "email", "",
                "user@example.com", "日报内容");
        assertThat(retried.status()).isEqualTo("SUCCESS");
        assertThat(retried.attempts()).isEqualTo(2);
        assertThat(retried.channelType()).isEqualTo("email");
        assertThat(sent).containsExactly("user@example.com|Plugento 主动推送|日报内容");

        failures.set(5);
        PushDeliveryApi.PushDeliveryView failed = service.deliver(1L, "manual", 7L, "EMAIL", "", "bad-target@example.com",
                "x");
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.attempts()).isEqualTo(2);
        assertThat(failed.lastError()).contains("smtp down");
        assertThatThrownBy(() -> service.deliver(1L, "manual", null, "email", "", "not-an-email", "x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deliver(1L, "manual", null, "slack", "", "x", "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("未配置 SMTP 主机：SmtpEmailSender 抛出明确错误")
    void smtpSenderRejectsMissingHost() {
        SmtpEmailSender sender = new SmtpEmailSender("", 587, "", "", "", true);
        assertThatThrownBy(() -> sender.send("a@b.com", "s", "t"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置 SMTP 主机");
    }
}
