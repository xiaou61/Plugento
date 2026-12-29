package io.github.xiaou61.plugento.kernel.api.knowledge;

import java.util.List;
import java.util.function.Consumer;

/** 工作台「问知识库」端口：成员选择知识库直接问答（不建会话、不建 Run，检索照常记检索日志）。 */
public interface KnowledgeAskApi {

    record AskMessage(String role, String content) {}

    record AskRequest(String question, List<String> kbKeys, List<AskMessage> history, List<String> tags) {
        public AskRequest(String question, List<String> kbKeys, List<AskMessage> history) {
            this(question, kbKeys, history, List.of());
        }
    }

    record AskCitation(int rank, long kbId, String kbName, String documentName, String anchor, String snippet,
            String sourceUrl, double score) {}

    /** 同步阻塞执行：先回调 onCitations，再流式回调 onDelta，结束回调 onDone；异常回调 onError 且不抛出。 */
    void ask(long workspaceId, long userId, AskRequest request, Consumer<String> onDelta,
            Consumer<List<AskCitation>> onCitations, Runnable onDone, Consumer<String> onError);
}
