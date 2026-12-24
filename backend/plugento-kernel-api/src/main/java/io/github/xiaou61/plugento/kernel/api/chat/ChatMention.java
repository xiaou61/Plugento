package io.github.xiaou61.plugento.kernel.api.chat;

/** 消息中的 @ 提及：type 为 "agent" 或 "user"；label 为展示文本（如 Agent 或成员显示名）。 */
public record ChatMention(String type, Long id, String label) {}
