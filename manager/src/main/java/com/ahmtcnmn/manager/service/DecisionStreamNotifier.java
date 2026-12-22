package com.ahmtcnmn.manager.service;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.context.request.async.DeferredResult;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.dto.Decision.DtoDecisionStream;
import com.ahmtcnmn.manager.model.Agent;

import jakarta.annotation.PreDestroy;

/**
 * Decision stream long-polling (Madde 16.5). Agent "?after=N&wait=S" ile sorar; değişiklik yoksa istek en fazla S saniye
 * bekletilir ve o Agent'a uyan yeni bir değişiklik commit edilince hemen yanıtlanır. Bağlantıyı yine Agent başlatır
 * (mimari değişmez 1: Manager Agent'a bağlanmaz). Beklerken Tomcat iş parçacığı tutulmaz (DeferredResult).
 *
 * Kaçan değişiklik olmasın diye sıra: önce bekleyenlere kaydol, sonra veritabanına bak. Başka Agent'a hedefli karar
 * bekleyeni uyandırmaz; süre dolunca boş yanıt döner (imleç yine ilerler).
 */
@Component
public class DecisionStreamNotifier {

    /** Agent'ın isteyebileceği en uzun bekleme; Agent'ın HTTP zaman aşımı (40 sn) bundan uzun olmalı. */
    static final int MAX_WAIT_SECONDS = 25;

    record Waiter(Agent agent, long after, DeferredResult<DtoDecisionStream> result) {}

    private final DecisionService decisionService;
    private final Set<Waiter> waiters = ConcurrentHashMap.newKeySet();
    // Uyandırma commit eden iş parçacığını (ör. event kaydı) bekletmesin; sıra korunsun diye tek iş parçacığı
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "decision-stream-notify");
        t.setDaemon(true);
        return t;
    });

    public DecisionStreamNotifier(DecisionService decisionService) {
        this.decisionService = decisionService;
    }

    /** after'dan sonraki değişiklikleri döner; yoksa waitSeconds (1–25) kadar yeni değişiklik bekler. */
    public DeferredResult<DtoDecisionStream> await(Agent agent, long after, int waitSeconds) {
        DeferredResult<DtoDecisionStream> result = new DeferredResult<>(clampWait(waitSeconds) * 1000L);
        Waiter w = new Waiter(agent, after, result);
        waiters.add(w);
        result.onCompletion(() -> waiters.remove(w));
        result.onError(t -> waiters.remove(w));
        result.onTimeout(() -> {
            waiters.remove(w);
            // Süre doldu: boş (ya da arada başka Agent'lara ait değişikliklerle ilerlemiş imleçli) yanıt
            try {
                result.setResult(decisionService.stream(agent, after, false));
            } catch (RuntimeException e) {
                result.setErrorResult(e);
            }
        });
        tryComplete(w);
        return result;
    }

    /** Agent'ın istediği bekleme 1–25 sn aralığına çekilir. */
    static int clampWait(int waitSeconds) {
        return Math.clamp(waitSeconds, 1, MAX_WAIT_SECONDS);
    }

    /** Yeni değişiklik commit edildi: bekleyenleri ayrı iş parçacığında kontrol et. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onChange(DecisionChangedEvent event) {
        if (waiters.isEmpty()) return;
        executor.execute(this::wakeAll);
    }

    void wakeAll() {
        for (Waiter w : List.copyOf(waiters)) {
            try {
                tryComplete(w);
            } catch (RuntimeException e) {
                ColorLogger.warn("Decision stream bekleyeni uyandırılamadı: " + e.getMessage());
            }
        }
    }

    private void tryComplete(Waiter w) {
        if (w.result().isSetOrExpired()) {
            waiters.remove(w);
            return;
        }
        DtoDecisionStream s = decisionService.stream(w.agent(), w.after(), false);
        if (!s.added().isEmpty() || !s.deleted().isEmpty()) {
            waiters.remove(w);
            w.result().setResult(s);
        }
    }

    int waiting() {
        return waiters.size();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
