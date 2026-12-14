package com.ahmtcnmn.manager.service.VirtualPatch;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.ahmtcnmn.manager.Libs.ColorLogger;

/**
 * Talep paketini Claude API'sine gönderip sanal yama YAML'ı ve testlerini alır (resmi Java SDK'sı).
 * Anahtar ai.anthropic.api-key (&lt;GİZLİ&gt;, config dışı dosyada) yoksa kapalıdır. Günlük çağrı sınırı ai.anthropic.daily-limit.
 * Çıktı mutlaka test kapısından geçer ve yetkili kullanıcı onaylar; model çıktısı doğrudan dağıtılmaz.
 */
@Component
public class ApiDraftProvider implements PatchDraftProvider {

    private static final Pattern RULE = Pattern.compile("(?s)###\\s*KURAL\\s*```(?:ya?ml)?\\s*\\n(.*?)```");
    private static final Pattern TESTS = Pattern.compile("(?s)###\\s*TESTLER\\s*```(?:ya?ml)?\\s*\\n(.*?)```");

    private final String apiKey;
    private final String model;
    private final int dailyLimit;
    private volatile AnthropicClient client;
    private final AtomicInteger usedToday = new AtomicInteger();
    private volatile LocalDate day = LocalDate.now();

    public ApiDraftProvider(@Value("${ai.anthropic.api-key:}") String apiKey,
            @Value("${ai.anthropic.model:claude-opus-5-5}") String model,
            @Value("${ai.anthropic.daily-limit:20}") int dailyLimit) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.dailyLimit = dailyLimit;
    }

    @Override
    public String name() {
        return "claude-api";
    }

    @Override
    public boolean available() {
        return !apiKey.isEmpty();
    }

    @Override
    public Draft draft(String requestPackage) {
        if (!available()) {
            throw new IllegalStateException("ai.anthropic.api-key tanımlı değil; talep paketini kopyalayıp taslağı elle yapıştırın");
        }
        synchronized (this) {
            if (!LocalDate.now().equals(day)) {
                day = LocalDate.now();
                usedToday.set(0);
            }
            if (usedToday.get() >= dailyLimit) {
                throw new IllegalStateException("Günlük LLM çağrı sınırı doldu (" + dailyLimit + ")");
            }
            usedToday.incrementAndGet();
            if (client == null) {
                client = AnthropicOkHttpClient.builder().apiKey(apiKey).build();
            }
        }
        MessageCreateParams params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.HIGH).build())
                .system("Sen bir web uygulama güvenlik duvarı kural yazarısın. Yalnız istenen biçimde, iki bölümle yanıt ver: "
                        + "'### KURAL' altında tek bir ```yaml bloğu (sanal yama), '### TESTLER' altında tek bir ```yaml bloğu (test dosyası). "
                        + "Başka açıklama yazma.")
                .addUserMessage(requestPackage)
                .build();
        long start = System.currentTimeMillis();
        Message response = client.messages().create(params);
        if (response.stopReason().isPresent() && response.stopReason().get().equals(StopReason.REFUSAL)) {
            throw new IllegalStateException("Model isteği reddetti; taslağı elle yazın");
        }
        StringBuilder text = new StringBuilder();
        response.content().forEach(b -> b.text().ifPresent(t -> text.append(t.text())));
        Matcher rule = RULE.matcher(text);
        Matcher tests = TESTS.matcher(text);
        if (!rule.find() || !tests.find()) {
            throw new IllegalStateException("Model yanıtında '### KURAL' ve '### TESTLER' YAML blokları bulunamadı");
        }
        ColorLogger.info("Sanal yama taslağı LLM'den alındı (" + model + ", " + (System.currentTimeMillis() - start) + " ms, giriş "
                + response.usage().inputTokens() + " / çıkış " + response.usage().outputTokens() + " token)");
        return new Draft(rule.group(1).strip() + "\n", tests.group(1).strip() + "\n");
    }
}
