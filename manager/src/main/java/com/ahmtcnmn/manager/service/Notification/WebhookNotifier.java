package com.ahmtcnmn.manager.service.Notification;

import java.time.Duration;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ahmtcnmn.manager.Libs.ColorLogger;

/**
 * Webhook (notifications.webhook-url): JSON {"text", "content", "title", "body"} POST eder. Slack "text"i,
 * Discord "content"i okur; kendi servisi olan kurum title/body alanlarını kullanır. Adres boşsa kapalı.
 */
@Component
public class WebhookNotifier implements Notifier {

    private static final int DISCORD_LIMIT = 1900;

    private final String url;
    private final RestClient http;

    public WebhookNotifier(@Value("${notifications.webhook-url:}") String url) {
        this.url = url == null ? "" : url.trim();
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(f).build();
    }

    @Override
    public String name() {
        return "webhook";
    }

    @Override
    public boolean enabled() {
        return !url.isEmpty();
    }

    @Override
    public boolean send(String title, String body) {
        String text = "*" + title + "*\n" + body;
        try {
            http.post().uri(url).contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("text", text, "content", text.length() > DISCORD_LIMIT ? text.substring(0, DISCORD_LIMIT) + "…" : text,
                            "title", title, "body", body))
                    .retrieve().toBodilessEntity();
            return true;
        } catch (Exception e) {
            ColorLogger.warn("Webhook bildirimi gönderilemedi: " + e.getMessage());
            return false;
        }
    }
}
