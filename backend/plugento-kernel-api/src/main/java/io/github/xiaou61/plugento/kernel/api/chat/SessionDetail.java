package io.github.xiaou61.plugento.kernel.api.chat;

import java.util.List;
import java.util.Map;

public record SessionDetail(SessionView session, List<MessageView> messages, List<SessionEventView> events,
        Long activeRunId, Map<Long, String> feedbackByRun, SessionPresenceView presence) {

    public SessionDetail {
        messages = messages == null ? List.of() : List.copyOf(messages);
        events = events == null ? List.of() : List.copyOf(events);
        feedbackByRun = feedbackByRun == null ? Map.of() : Map.copyOf(feedbackByRun);
        presence = presence == null ? new SessionPresenceView(0, List.of()) : presence;
    }

    public SessionDetail(SessionView session, List<MessageView> messages, List<SessionEventView> events,
            Long activeRunId, Map<Long, String> feedbackByRun) {
        this(session, messages, events, activeRunId, feedbackByRun, null);
    }

    public SessionDetail(SessionView session, List<MessageView> messages, List<SessionEventView> events,
            Long activeRunId) {
        this(session, messages, events, activeRunId, Map.of(), null);
    }

    public SessionDetail(SessionView session, List<MessageView> messages) {
        this(session, messages, List.of(), null, Map.of(), null);
    }
}
