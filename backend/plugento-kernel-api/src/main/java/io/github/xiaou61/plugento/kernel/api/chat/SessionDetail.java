package io.github.xiaou61.plugento.kernel.api.chat;

import java.util.List;

public record SessionDetail(SessionView session, List<MessageView> messages, List<SessionEventView> events,
        Long activeRunId) {

    public SessionDetail {
        messages = messages == null ? List.of() : List.copyOf(messages);
        events = events == null ? List.of() : List.copyOf(events);
    }

    public SessionDetail(SessionView session, List<MessageView> messages) {
        this(session, messages, List.of(), null);
    }
}
