package com.ahmtcnmn.manager.dto.VirtualPatch;

import java.time.Duration;
import java.time.Instant;

import com.ahmtcnmn.manager.model.VirtualPatch;
import com.ahmtcnmn.manager.model.VirtualPatchStatus;

/**
 * Panel: sanal yama ve ölçütler. protectionDelay: duyuru → monitor'da dağıtım; enforceDelay: duyuru → engelleme (TÜBİTAK H4).
 * hits: kuralın yakaladığı event sayısı. testReport: son test kapısı sonucu (JSON metni).
 */
public record DtoVirtualPatch(
        Long id,
        String vulnerabilityId,
        String vulnerabilitySummary,
        String ruleName,
        VirtualPatchStatus status,
        String yaml,
        String testsYaml,
        String testReport,
        String createdBy,
        String requestedBy,
        String approvedBy,
        String rejectReason,
        Instant announcedAt,
        Instant requestedAt,
        Instant draftedAt,
        Instant testedAt,
        Instant approvedAt,
        Instant deployedAt,
        Instant enforcedAt,
        Instant retiredAt,
        Long protectionDelaySeconds,
        Long enforceDelaySeconds,
        long hits) {

    public static DtoVirtualPatch from(VirtualPatch p, long hits) {
        return new DtoVirtualPatch(p.getId(), p.getVulnerability().getId(), p.getVulnerability().getSummary(), p.getRuleName(),
                p.getStatus(), p.getYaml(), p.getTestsYaml(), p.getTestReport(), p.getCreatedBy(), p.getRequestedBy(),
                p.getApprovedBy(), p.getRejectReason(), p.getAnnouncedAt(), p.getRequestedAt(), p.getDraftedAt(), p.getTestedAt(),
                p.getApprovedAt(), p.getDeployedAt(), p.getEnforcedAt(), p.getRetiredAt(),
                seconds(p.getAnnouncedAt(), p.getDeployedAt()), seconds(p.getAnnouncedAt(), p.getEnforcedAt()), hits);
    }

    private static Long seconds(Instant from, Instant to) {
        return from == null || to == null ? null : Duration.between(from, to).getSeconds();
    }
}
