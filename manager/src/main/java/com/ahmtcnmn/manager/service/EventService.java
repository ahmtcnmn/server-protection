package com.ahmtcnmn.manager.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;

import com.ahmtcnmn.engine.scenario.ThresholdCounter;
import com.ahmtcnmn.engine.spec.ActionSpec;
import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.Libs.LogMasking;
import com.ahmtcnmn.manager.Search.EventSearch;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.AgentNotFoundException;
import com.ahmtcnmn.manager.dto.DtoEventTypeCount;
import com.ahmtcnmn.manager.dto.EventTypeCount;
import com.ahmtcnmn.manager.dto.Event.DtoEventRequest;
import com.ahmtcnmn.manager.dto.Event.DtoEventResponse;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.model.Events;
import com.ahmtcnmn.manager.repository.EventsRepository;
import com.ahmtcnmn.manager.service.LoginProtection.LoginSettingsCache;
import com.ahmtcnmn.manager.service.Rules.RuleService;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class EventService {

    private final DecisionService decisionService;

    private final EventsRepository eventsRepository;

    private final RuleService ruleService;

    private final TrustedIpCache trustedIpCache;

    private final LoginSettingsCache loginSettings;

    // Kural eşiği sayacı (bellekte; Manager yeniden başlayınca sayımlar sıfırlanır, alert ve kararlar DB'de kalır)
    private final ThresholdCounter thresholdCounter = new ThresholdCounter();

    // Global gözlem modu (Madde 8): açıksa block kurallar da simüle karar üretir, Agent'a hiçbir karar gitmez.
    // Panelden elle verilen banlar bundan etkilenmez.
    @Value("${security.simulation-global:false}")
    private boolean simulationGlobal;

    public List<DtoEventTypeCount> getEventTypeBreakdown(Long agentId) {
        List<EventTypeCount> rawCounts = eventsRepository.countByEventType(agentId);

    long total = rawCounts.stream()
        .mapToLong(EventTypeCount::getCount)
        .sum();

    return rawCounts.stream()
        .map(row -> new DtoEventTypeCount(
            row.getType(),
            row.getCount(),
            total == 0 ? 0.0 : (row.getCount() * 100.0) / total
        ))
        .toList();
    }
    
    public String createEvent(DtoEventRequest eventRequest, HttpServletRequest request) {
        Agent agent = (Agent) request.getAttribute("authenticatedAgent");
        if (agent == null) {
            throw new AgentNotFoundException(MessageType.AGENT_NOT_FOUND, "Agent not found");
        }

        Events event = new Events();
        event.setAgent(agent);                          
        event.setEventType(eventRequest.eventType());   
        event.setSeverity(eventRequest.severity());
        // Basic Auth kullanıcı adı maskelenir (Madde 18c): denenen ad saldırganın metnidir, bazen yanlışlıkla parola
        event.setRawData(LogMasking.maskRawLine(eventRequest.rawData()));
        event.setSourceIp(eventRequest.sourceIp());
        event.setRule(eventRequest.rule());
        event.setMatchField(eventRequest.matchField());
        event.setMatched(eventRequest.matched());
        event.setParser(eventRequest.parser());
        event.setFields(maskUser(limitFields(eventRequest.fields())));
        event.setObservedAt(eventRequest.observedAt());
        event.setQueued(Boolean.TRUE.equals(eventRequest.queued()));
        event.setTimestamp(Instant.now());              
        
        eventsRepository.save(event);  
        
        // Kuyruktan geç gelen event'ler eşiğe sayılmaz: hepsi aynı anda gelip sahte bir "patlama" gibi görünür
        // ve saatler önceki bir saldırı için şimdi ban verilirdi (roadmap 1.5)
        if (!event.getQueued()) {
            checkThreatThreshold(event);
        }
                        
        return "Event created successfully";
    }

    // Alan değerleri DB'de şişmesin (Agent zaten 2 KB'ta kesiyor; bu yalnız ikinci emniyet)
    private static final int MAX_FIELD_VALUE = 4096;

    private static Map<String, String> limitFields(Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) return null;
        Map<String, String> result = new LinkedHashMap<>();
        fields.forEach((k, v) -> {
            if (k != null && v != null && k.length() <= 64) {
                result.put(k, v.length() > MAX_FIELD_VALUE ? v.substring(0, MAX_FIELD_VALUE) : v);
            }
        });
        return result;
    }

    private static Map<String, String> maskUser(Map<String, String> fields) {
        if (fields != null && fields.containsKey("user")) {
            fields.put("user", LogMasking.maskUser(fields.get("user")));
        }
        return fields;
    }

    public Page<DtoEventResponse> listEvents(
                                            Long agentId, String type, Integer severityMin,
                                            Integer severityMax, Instant from, Instant to,
                                            String search, Pageable pageable) {
        Specification<Events> spec = EventSearch.hasAgentId(null);
        spec = spec.and(EventSearch.hasAgentId(agentId));
        spec = spec.and(EventSearch.hasType(type));
        spec = spec.and(EventSearch.severityBetween(severityMin, severityMax));
        spec = spec.and(EventSearch.timestampBetween(from, to));
        spec = spec.and(EventSearch.rawDataContains(search));
        
        return eventsRepository.findAll(spec, pageable).map(DtoEventResponse::from);
    }

    /**
     * Kuralın eylemine göre karar: action.mode=block ise aynı IP'den action.window içinde action.threshold kadar
     * bu kurala ait event varsa ban. monitor modundaki ya da Manager'ın tanımadığı kurallar yalnız kaydedilir.
     * Sayım engine'deki ThresholdCounter ile bellekte yapılır (Madde 9): Agent'ın Replay modu aynı sınıfı kullanır,
     * canlı ile Replay aynı kararı verir. Kuyruktan gelen event'ler buraya hiç gelmez, sayıma da girmez.
     */
    public void checkThreatThreshold(Events savedEvent) {
        ActionSpec ruleAction = ruleService.action(savedEvent.getRule()).orElse(null);
        // login-bruteforce'un eşiği panelden ayarlanan global deneme hakkıdır (Madde 18c); pencere kuralın kendi window'u
        ActionSpec action = ruleAction == null ? null : new ActionSpec(ruleAction.mode(),
                loginSettings.thresholdFor(savedEvent.getRule(), ruleAction.threshold()), ruleAction.window(), ruleAction.skipTrusted());
        thresholdCounter.record(savedEvent.getRule(), savedEvent.getSourceIp(), action, savedEvent.getTimestamp())
                .ifPresent(hit -> {
                    // Kısmi güven (Madde 18b): yalnız skipTrusted işaretli (yumuşak) kurallar güvenilir IP'yi banlamaz.
                    // Olay kayıtlı kalır; alert ve karar açılmaz.
                    if (action != null && action.skipTrusted() && trustedIpCache.isTrusted(hit.ip(), savedEvent.getTimestamp())) {
                        ColorLogger.info("IP " + hit.ip() + " kısmi güvenilir, " + hit.rule() + " kuralı karar üretmedi ("
                                + hit.count() + " olay)");
                        return;
                    }
                    // Whitelist, mükerrer ban ve süre kontrolü DecisionService'te
                    decisionService.raiseScenario("rule:" + hit.rule(), savedEvent.getAgent(), hit.ip(),
                            hit.rule(), hit.windowStart(), hit.count(), hit.simulated() || simulationGlobal);
                });
    }
}
