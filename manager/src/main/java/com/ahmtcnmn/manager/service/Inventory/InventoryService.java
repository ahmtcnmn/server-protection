package com.ahmtcnmn.manager.service.Inventory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ahmtcnmn.engine.inventory.Inventory;
import com.ahmtcnmn.engine.inventory.InventoryItem;
import com.ahmtcnmn.engine.spec.AppliesToSpec.Ecosystem;
import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.common.exception.MessageType;
import com.ahmtcnmn.manager.common.exceptionController.ResourceNotFoundException;
import com.ahmtcnmn.manager.common.exceptionController.ValidationException;
import com.ahmtcnmn.manager.dto.Inventory.DtoInventoryResponse;
import com.ahmtcnmn.manager.model.Agent;
import com.ahmtcnmn.manager.model.InventorySnapshot;
import com.ahmtcnmn.manager.model.SoftwareItem;
import com.ahmtcnmn.manager.repository.AgentRepository;
import com.ahmtcnmn.manager.repository.InventorySnapshotRepository;
import com.ahmtcnmn.manager.repository.SoftwareItemRepository;

import lombok.RequiredArgsConstructor;

/**
 * Agent envanterlerini saklar (Madde 17.3). Hash Manager'da yeniden hesaplanır (Agent'ın söylediğine güvenilmez).
 * Aynı hash tekrar gelirse yeni snapshot açılmaz. Agent başına son KEEP snapshot tutulur. Yeni snapshot'ın
 * matchedAt'i boştur; VulnerabilityMatcher bir sonraki turda (≤ 15 sn) eşleştirir.
 */
@Service
@RequiredArgsConstructor
public class InventoryService {

    static final int KEEP = 30;
    static final int MAX_ITEMS = 20_000;
    // Agent'tan gelen metinler: kontrol karakteri yok, uzunluk sütunlara sığar
    private static final Pattern SAFE = Pattern.compile("^[^\\p{Cntrl}]{1,128}$");
    private static final Pattern SAFE_PATH = Pattern.compile("^[^\\p{Cntrl}]{1,512}$");

    private final InventorySnapshotRepository snapshotRepository;
    private final SoftwareItemRepository itemRepository;
    private final AgentRepository agentRepository;

    @Transactional
    public String receive(Agent agent, Inventory received) {
        if (received == null || received.items() == null) {
            throw new ValidationException(MessageType.INVALID_INVENTORY, "envanter boş");
        }
        if (received.items().size() > MAX_ITEMS) {
            throw new ValidationException(MessageType.INVALID_INVENTORY, "envanter en fazla " + MAX_ITEMS + " yazılım içerebilir");
        }
        for (InventoryItem i : received.items()) {
            if (i == null || i.ecosystem() == null || !safe(i.name()) || !safe(i.version())
                    || (i.sourceName() != null && !safe(i.sourceName())) || (i.path() != null && !SAFE_PATH.matcher(i.path()).matches())) {
                throw new ValidationException(MessageType.INVALID_INVENTORY, "geçersiz envanter öğesi: " + i);
            }
        }
        Inventory.OsInfo os = received.os();
        Inventory inventory = Inventory.of(os, received.items());
        String hash = inventory.hash();
        if (hash.equals(agent.getInventoryHash())) {
            return hash;
        }
        InventorySnapshot s = new InventorySnapshot();
        s.setAgent(agent);
        s.setHash(hash);
        if (os != null) {
            s.setOsId(cut(os.id(), 32));
            s.setOsVersionId(cut(os.versionId(), 32));
            s.setOsCodename(cut(os.codename(), 32));
            s.setOsPrettyName(cut(os.prettyName(), 128));
        }
        s.setItemCount(inventory.items().size());
        s.setReceivedAt(Instant.now());
        snapshotRepository.save(s);
        List<SoftwareItem> rows = new ArrayList<>(inventory.items().size());
        for (InventoryItem i : inventory.items()) {
            SoftwareItem row = new SoftwareItem();
            row.setSnapshot(s);
            row.setEcosystem(i.ecosystem().yamlName());
            row.setName(i.name());
            row.setSourceName(i.sourceName());
            row.setVersion(i.version());
            row.setPath(i.path());
            row.setExposed(i.exposed());
            rows.add(row);
        }
        itemRepository.saveAll(rows);
        agent.setInventoryHash(hash);
        agentRepository.save(agent);
        prune(agent.getId());
        ColorLogger.info("Envanter alındı: " + agent.getHostname() + " — " + rows.size() + " yazılım (hash " + hash.substring(0, 8) + ")");
        return hash;
    }

    private void prune(Long agentId) {
        List<InventorySnapshot> all = snapshotRepository.findByAgentIdOrderByReceivedAtDescIdDesc(agentId);
        if (all.size() <= KEEP) return;
        List<Long> old = all.subList(KEEP, all.size()).stream().map(InventorySnapshot::getId).toList();
        itemRepository.deleteBySnapshotIds(old);
        snapshotRepository.deleteAllById(old);
    }

    /** Snapshot'taki yazılımlar engine biçiminde (eşleştirme için). */
    @Transactional(readOnly = true)
    public List<InventoryItem> items(Long snapshotId) {
        return itemRepository.findBySnapshotIdOrderByEcosystemAscNameAsc(snapshotId).stream()
                .map(r -> new InventoryItem(Ecosystem.fromYaml(r.getEcosystem()).orElseThrow(), r.getName(), r.getSourceName(),
                        r.getVersion(), r.getPath(), r.isExposed()))
                .toList();
    }

    @Transactional(readOnly = true)
    public DtoInventoryResponse latest(Long agentId) {
        Agent agent = agentRepository.findById(agentId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageType.AGENT_NOT_FOUND, "Agent " + agentId + " yok"));
        List<InventorySnapshot> snapshots = snapshotRepository.findByAgentIdOrderByReceivedAtDescIdDesc(agentId);
        if (snapshots.isEmpty()) {
            return new DtoInventoryResponse(agentId, agent.getHostname(), null, null, null, null, null, 0, List.of(),
                    new DtoInventoryResponse.Changes(null, List.of(), List.of(), List.of()));
        }
        InventorySnapshot s = snapshots.get(0);
        List<DtoInventoryResponse.Item> items = rows(s.getId());
        DtoInventoryResponse.Changes changes = snapshots.size() > 1
                ? diff(rows(snapshots.get(1).getId()), items, snapshots.get(1).getReceivedAt())
                : new DtoInventoryResponse.Changes(null, List.of(), List.of(), List.of());
        return new DtoInventoryResponse(agentId, agent.getHostname(), s.getId(), s.getHash(),
                s.getOsPrettyName() != null ? s.getOsPrettyName() : s.getOsId(), s.getReceivedAt(), s.getMatchedAt(),
                snapshots.size(), items, changes);
    }

    private List<DtoInventoryResponse.Item> rows(Long snapshotId) {
        return itemRepository.findBySnapshotIdOrderByEcosystemAscNameAsc(snapshotId).stream()
                .map(r -> new DtoInventoryResponse.Item(r.getEcosystem(), r.getName(), r.getSourceName(), r.getVersion(), r.getPath(), r.isExposed()))
                .toList();
    }

    /** Anahtar: ekosistem + ad + yol (aynı eklenti iki sitede ayrı yazılımdır). */
    static DtoInventoryResponse.Changes diff(List<DtoInventoryResponse.Item> before, List<DtoInventoryResponse.Item> after, Instant previousAt) {
        Map<String, DtoInventoryResponse.Item> old = new LinkedHashMap<>();
        before.forEach(i -> old.put(key(i), i));
        List<DtoInventoryResponse.Item> added = new ArrayList<>();
        List<DtoInventoryResponse.Changed> changed = new ArrayList<>();
        for (DtoInventoryResponse.Item i : after) {
            DtoInventoryResponse.Item prev = old.remove(key(i));
            if (prev == null) {
                added.add(i);
            } else if (!prev.version().equals(i.version())) {
                changed.add(new DtoInventoryResponse.Changed(i.ecosystem(), i.name(), i.path(), prev.version(), i.version()));
            }
        }
        return new DtoInventoryResponse.Changes(previousAt, added, List.copyOf(old.values()), changed);
    }

    private static String key(DtoInventoryResponse.Item i) {
        return i.ecosystem() + "\u0000" + i.name() + "\u0000" + Objects.toString(i.path(), "");
    }

    private static boolean safe(String s) {
        return s != null && SAFE.matcher(s).matches();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
