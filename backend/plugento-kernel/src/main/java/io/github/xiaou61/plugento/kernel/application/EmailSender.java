package io.github.xiaou61.plugento.kernel.application;

/** 邮件推送通道端口（ADR-0086）：纯文本邮件；未配置 SMTP 或发送失败抛出异常。 */
public interface EmailSender {

    void send(String to, String subject, String text);
}
