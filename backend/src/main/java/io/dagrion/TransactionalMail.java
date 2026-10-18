package io.dagrion;

import java.time.Duration;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.http.client.JdkClientHttpRequestFactory;

@Component
public class TransactionalMail implements AccountMail {
  private final Environment env;
  private final RestClient client;
  public TransactionalMail(Environment env) {
    this.env = env;
    var factory = new JdkClientHttpRequestFactory(java.net.http.HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5)).build());
    factory.setReadTimeout(Duration.ofSeconds(10));
    client = RestClient.builder().requestFactory(factory).build();
  }
  public boolean configured() {
    if (env.getProperty("EMAIL_PROVIDER", "").equals("smtp"))
      return !env.getProperty("SMTP_HOST", "").isBlank() && !env.getProperty("EMAIL_FROM", "").isBlank();
    return Set.of("resend", "brevo").contains(env.getProperty("EMAIL_PROVIDER", ""))
        && !env.getProperty("EMAIL_API_KEY", "").isBlank()
        && !env.getProperty("EMAIL_FROM", "").isBlank();
  }
  public void send(String to, String subject, String text) {
    if (!configured()) throw new IllegalStateException("Email delivery is not configured");
    String from = env.getRequiredProperty("EMAIL_FROM");
    String key = env.getProperty("EMAIL_API_KEY", "");
    try {
      if (env.getProperty("EMAIL_PROVIDER", "").equals("smtp")) {
        var sender = new org.springframework.mail.javamail.JavaMailSenderImpl();
        sender.setHost(env.getRequiredProperty("SMTP_HOST"));
        sender.setPort(env.getProperty("SMTP_PORT", Integer.class, 587));
        sender.setUsername(env.getProperty("SMTP_USERNAME", ""));
        sender.setPassword(env.getProperty("SMTP_PASSWORD", ""));
        var properties = sender.getJavaMailProperties();
        boolean tls = env.getProperty("SMTP_STARTTLS", Boolean.class, true);
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(tls));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(tls));
        properties.setProperty("mail.smtp.auth", Boolean.toString(!sender.getUsername().isBlank()));
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "10000");
        properties.setProperty("mail.smtp.writetimeout", "10000");
        sender.setDefaultEncoding("UTF-8");
        var message = new org.springframework.mail.javamail.MimeMessageHelper(sender.createMimeMessage(), "UTF-8");
        message.setFrom(from); message.setTo(to); message.setSubject(subject); message.setText(text, false);
        sender.send(message.getMimeMessage());
      } else if (env.getProperty("EMAIL_PROVIDER", "").equals("resend")) {
        client.post().uri("https://api.resend.com/emails").header("Authorization", "Bearer " + key)
            .body(Map.of("from", from, "to", List.of(to), "subject", subject, "text", text))
            .retrieve().toBodilessEntity();
      } else {
        client.post().uri("https://api.brevo.com/v3/smtp/email").header("api-key", key)
            .body(Map.of("sender", Map.of("email", from, "name", "Dagrion"),
                "to", List.of(Map.of("email", to)), "subject", subject, "textContent", text))
            .retrieve().toBodilessEntity();
      }
    } catch (Exception failure) {
      // Provider exceptions may contain request bodies or credentials. Do not propagate them.
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "Email delivery unavailable");
    }
  }
}
