package com.ahmtcnmn.agent.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ahmtcnmn.agent.Dto.Decision.DtoAgentDecision;
import com.ahmtcnmn.agent.Dto.Decision.DtoDecisionStream;
import com.ahmtcnmn.agent.Libs.ColorLogger;
import com.ahmtcnmn.agent.model.AgentState;
import com.ahmtcnmn.agent.repository.AgentStateRepository;
import com.ahmtcnmn.agent.service.IpService.DecisionEnforcer;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;

/**
 * Manager'daki ban kararlarını çeker (decision stream, CrowdSec modeli).
 * - Açılışta: önce H2'deki kayıtla ufw eşitlenir (Manager kapalı olsa bile engeller yerinde kalır),
 *   sonra Manager'dan tam liste (startup=true) alınır.
 * - Sonra long-polling (Madde 16.5): "?after=cursor&wait=25" ile sorulur; Manager yeni karar olunca hemen, yoksa en
 *   geç 25 sn sonra yanıt verir ve hemen yeniden sorulur. Bağlantıyı Agent başlatır (Manager Agent'a bağlanmaz).
 *   Ayrı iş parçacığında çalışır: Spring zamanlayıcısı tek iş parçacıklı, 25 sn bekleme heartbeat'i geciktirmesin.
 * - agent.decision-stream.wait-seconds=0 → eski davranış (10 sn'de bir kısa sorgu).
 * - Manager'a ulaşılamazsa geri çekilme: 1, 2, 4 ... en fazla 30 sn.
 */
@Component
@RequiredArgsConstructor
public class DecisionStreamTask {

    private static final String STREAM_URI = "/api/agent/decisions/stream";

    // ufw başarısız olursa tam senkron bu kadar sonra yeniden denenir (her turda hata basılmasın)
    private static final long RESYNC_DELAY_MS = 60_000;
    // Art arda dönen yanıtlar arasında en az bu kadar beklenir: saldırı anında control kovası (60/dk) bitmesin
    static final long MIN_GAP_MS = 200;
    static final long MAX_BACKOFF_MS = 30_000;
    private static final long LEGACY_INTERVAL_MS = 10_000;

    private final RestClient restClient;
    private final DecisionEnforcer enforcer;
    private final AgentStateRepository stateRepository;
    private final ManagerConnection managerConnection;

    @Value("${manager.api-key}")
    private String apiKey;

    // Manager'ın bekletebileceği en uzun süre 25 sn; HTTP okuma zaman aşımı (RestClientConfig) bundan uzun olmalı
    @Value("${agent.decision-stream.wait-seconds:25}")
    private int waitSeconds;

    // Manager'la tam senkron yapıldı mı? (her açılışta bir kez gerekir)
    private volatile boolean synced = false;
    private volatile long nextFullSyncAt = 0;
    private volatile boolean running = false;
    private Thread worker;

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        enforcer.reconcileUfw();
        running = true;
        worker = new Thread(this::loop, "decision-stream");
        worker.setDaemon(true);
        worker.start();
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (worker != null) worker.interrupt();
    }

    /** Manager'a ulaşılamazken süresi dolan banlar yine de kalkar (eskiden poll içindeydi, 10 sn'de bir). */
    @Scheduled(fixedDelay = 10000, initialDelay = 13000)
    public void expire() {
        enforcer.expireLocally(managerConnection);
    }

    private void loop() {
        long backoff = 0;
        try {
            Thread.sleep(3000);
            while (running) {
                long started = System.currentTimeMillis();
                try {
                    if (!synced && started < nextFullSyncAt) {
                        Thread.sleep(Math.min(nextFullSyncAt - started, 1000));
                        continue;
                    }
                    if (!synced) {
                        fullSync();
                    } else {
                        incremental();
                    }
                    managerConnection.up();
                    backoff = 0;
                    long elapsed = System.currentTimeMillis() - started;
                    Thread.sleep(waitSeconds <= 0 ? LEGACY_INTERVAL_MS : Math.max(0, MIN_GAP_MS - elapsed));
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    managerConnection.down(e);
                    backoff = nextBackoff(backoff);
                    Thread.sleep(backoff);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();   // kapanış
        }
    }

    /** Hata sonrası bekleme: 1 sn'den başlar, her hatada iki katına çıkar, en fazla 30 sn. */
    static long nextBackoff(long current) {
        return current <= 0 ? 1000 : Math.min(current * 2, MAX_BACKOFF_MS);
    }

    private void fullSync() {
        DtoDecisionStream s = fetch("?startup=true");
        enforcer.replaceAll(s.added());
        saveCursor(s.lastChangeId());
        synced = true;
        ColorLogger.info("KARAR", "Manager ile senkron: " + s.added().size() + " aktif karar");
    }

    private void incremental() {
        long cursor = readCursor();
        DtoDecisionStream s = fetch("?after=" + cursor + (waitSeconds > 0 ? "&wait=" + waitSeconds : ""));
        for (DtoAgentDecision d : s.added()) {
            ColorLogger.info("KARAR", "#" + d.id() + " yeni ban: " + d.value());
            if (!enforcer.apply(d)) {
                scheduleResync();
            }
        }
        for (DtoAgentDecision d : s.deleted()) {
            ColorLogger.info("KARAR", "#" + d.id() + " kaldırıldı: " + d.value());
            enforcer.remove(d, "karar kaldırıldı");
        }
        if (s.lastChangeId() != cursor) {
            saveCursor(s.lastChangeId());
        }
    }

    private void scheduleResync() {
        synced = false;
        nextFullSyncAt = System.currentTimeMillis() + RESYNC_DELAY_MS;
        ColorLogger.warn("KARAR", "Karar uygulanamadı, 1 dk sonra Manager ile tam senkron yeniden denenecek");
    }

    private DtoDecisionStream fetch(String query) {
        DtoDecisionStream s = restClient.get()
                .uri(STREAM_URI + query)
                .header("X-API-KEY", apiKey)
                .retrieve()
                .body(DtoDecisionStream.class);
        if (s == null) {
            throw new IllegalStateException("Decision stream boş yanıt döndü");
        }
        return s;
    }

    private long readCursor() {
        return stateRepository.findById(AgentState.DECISION_CURSOR)
                .map(st -> Long.parseLong(st.getValue()))
                .orElse(0L);
    }

    private void saveCursor(long id) {
        stateRepository.save(new AgentState(AgentState.DECISION_CURSOR, String.valueOf(id)));
    }
}
