package com.ahmtcnmn.agent.client;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;

import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ahmtcnmn.agent.Dto.Heartbeat.DtoHeartbeatRequest;
import com.ahmtcnmn.agent.Dto.Heartbeat.DtoHeartbeatResponse;
import com.ahmtcnmn.agent.Dto.responder.DtoEventRequest;
import com.ahmtcnmn.agent.Libs.ColorLogger;
import com.ahmtcnmn.agent.inventory.InventoryService;
import com.ahmtcnmn.agent.service.MyRestClient;
import com.ahmtcnmn.agent.service.QueueService;
import com.ahmtcnmn.agent.service.RuleService;
import com.ahmtcnmn.agent.service.SensitiveDataMasker;
import com.ahmtcnmn.engine.Detection;
import com.ahmtcnmn.engine.ParsedLine;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class HeartbeatTask {

    // Event'e eklenen alan değerleri ve yakalanan metin bu uzunlukta kesilir
    private static final int MAX_FIELD = 2048;
    private static final int MAX_MATCHED = 200;

    private final MyRestClient myRestClient;
    private final RestClient restClient;
    private final QueueService queueService;
    private final ManagerConnection managerConnection;
    private final RuleService ruleService;
    private final RuleSync ruleSync;
    private final InventoryService inventoryService;
    private final SensitiveDataMasker masker;
    private final com.ahmtcnmn.agent.loginprotection.LoginProtectionService loginProtection;

    @Value("${manager.api-key}")
    private String apiKey;

    @Value("${manager.post-url}")
    private String managerPostUrl;

    @Value("${manager.event-url-sql}")
    private String managerEventSqlUrl;

    
    @Scheduled(fixedRate = 30000)          // her 30 saniyede bir
    public void sendHeartbeat() {
        try {
            DtoHeartbeatResponse response = restClient.post()
                .uri(managerPostUrl)
                .header("X-API-KEY", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new DtoHeartbeatRequest(ruleService.version(), inventoryService.hash()))
                .retrieve()
                .body(DtoHeartbeatResponse.class);
            managerConnection.up();
            ColorLogger.info("HEARTBEAT", "Gönderildi (her 30 sn)");
            queueService.processPendingEvents();
            if (response != null) {
                ruleSync.sync(response.rulesVersion());
            }
            inventoryService.sendIfNeeded(response != null && response.inventoryRequested());
            if (response != null) {
                loginProtection.sync(response.loginProtectionVersion());
            }
        } catch (Exception e) {
            // Manager erişilemez — logla, çökme (Faz 9'da offline kuyruk)
            if (managerConnection.isDown()) {
                ColorLogger.warn("HEARTBEAT", "Gönderilemedi, 30 sn sonra tekrar denenecek");
            }
            managerConnection.down(e);
        }
    }

    public boolean sendDetectedEvent(ParsedLine line, Detection detection, Instant observedAt) {
        String sourceIp = line.field("sourceIp");
        DtoEventRequest event = DtoEventRequest.builder()
            .eventType(detection.eventType())
            .severity(detection.severity())
            .rawData(com.ahmtcnmn.agent.Libs.UserMasking.maskRawLine(masker.mask(line.raw())))
            .sourceIp(sourceIp)
            .rule(detection.rule())
            .matchField(detection.field())
            .matched(cut(masker.mask(detection.matched()), MAX_MATCHED))
            .parser(line.parser())
            .fields(eventFields(line, masker))
            .observedAt(observedAt)
            .queued(false)
            .build();
        try {
            myRestClient.postRestClient(managerEventSqlUrl, event);
            managerConnection.up();
            ColorLogger.success("MANAGER", "Event iletildi: " + detection.eventType() + " (ip " + sourceIp + ")");
            return true;
        } catch (Exception e) {
            managerConnection.down(e);
            // Geç teslim edilecek: Manager bunu eşiğe saymaz (eski saldırı için şimdi ban vermesin)
            queueService.savePendingRequest(managerEventSqlUrl, event.toBuilder().queued(true).build());
            return false;
        }
    }

    /** Parser alanları (hassas değerler maskeli); ham satırın aynısı olan alan (raw-line'daki message) tekrar gönderilmez. */
    private static Map<String, String> eventFields(ParsedLine line, SensitiveDataMasker masker) {
        Map<String, String> fields = new LinkedHashMap<>();
        line.fields().forEach((k, v) -> {
            if (v.equals(line.raw())) return;
            // Basic Auth kullanıcı adı maskelenir (Madde 18d): denenen ad bazen yanlışlıkla parola
            String value = k.equals("user") ? com.ahmtcnmn.agent.Libs.UserMasking.maskUser(v) : masker.mask(v);
            fields.put(k, cut(value, MAX_FIELD));
        });
        return fields;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
