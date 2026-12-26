package io.github.xiaou61.plugento.intent;

import java.util.List;

/** 意图与歧义信号：只保存派生属性，不保存原始用户消息。 */
public record IntentSignal(
        boolean ok,
        String intent,
        int confidence,
        boolean ambiguous,
        List<String> missing,
        String clarifyQuestion,
        String recognizer,
        long latencyMs,
        String error) {

    public IntentSignal {
        intent = intent == null ? "" : intent;
        missing = missing == null ? List.of() : List.copyOf(missing);
        clarifyQuestion = clarifyQuestion == null ? "" : clarifyQuestion;
        recognizer = recognizer == null ? "" : recognizer;
        error = error == null ? "" : error;
    }

    public static IntentSignal fallback(String recognizer, long latencyMs, String error) {
        return new IntentSignal(false, "", 0, false, List.of(), "", recognizer, latencyMs, error);
    }
}
