package io.github.xiaou61.plugento.kernel.application;

import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/** SMTP 邮件发送（ADR-0086）：配置来自 plugento.smtp.* / PLUGENTO_SMTP_*，未配置主机时抛出明确错误。 */
@Component
public class SmtpEmailSender implements EmailSender {

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final String from;
    private final boolean starttls;

    public SmtpEmailSender(@Value("${plugento.smtp.host:}") String host,
            @Value("${plugento.smtp.port:587}") int port,
            @Value("${plugento.smtp.username:}") String username,
            @Value("${plugento.smtp.password:}") String password,
            @Value("${plugento.smtp.from:}") String from,
            @Value("${plugento.smtp.starttls:true}") boolean starttls) {
        this.host = host == null ? "" : host.trim();
        this.port = port <= 0 ? 587 : port;
        this.username = username == null ? "" : username.trim();
        this.password = password == null ? "" : password;
        this.from = from == null ? "" : from.trim();
        this.starttls = starttls;
    }

    @Override
    public void send(String to, String subject, String text) {
        if (host.isEmpty()) {
            throw new IllegalStateException("未配置 SMTP 主机（PLUGENTO_SMTP_HOST）");
        }
        String recipient = to == null ? "" : to.trim();
        if (recipient.isEmpty() || !recipient.contains("@")) {
            throw new IllegalArgumentException("邮箱地址不合法");
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(recipient);
        message.setFrom(senderAddress());
        message.setSubject(subject == null ? "" : subject);
        message.setText(text == null ? "" : text);
        mailSender().send(message);
    }

    private String senderAddress() {
        if (!from.isEmpty()) {
            return from;
        }
        if (username.contains("@")) {
            return username;
        }
        return "no-reply@plugento.local";
    }

    private JavaMailSenderImpl mailSender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (!username.isEmpty()) {
            sender.setUsername(username);
            sender.setPassword(password);
        }
        Properties props = sender.getJavaMailProperties();
        props.put("mail.smtp.connectiontimeout", "8000");
        props.put("mail.smtp.timeout", "8000");
        props.put("mail.smtp.writetimeout", "8000");
        props.put("mail.smtp.auth", String.valueOf(!username.isEmpty()));
        props.put("mail.smtp.starttls.enable", String.valueOf(starttls));
        return sender;
    }
}
