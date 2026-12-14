package com.ahmtcnmn.manager.dto.VirtualPatch;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Panele yapıştırılan taslak. createdBy: MANUAL (elle yazıldı) ya da AI_MANUAL (asistana yazdırıldı). */
public record DtoVirtualPatchDraft(
        @NotBlank @Size(max = 32768) String yaml,
        @NotBlank @Size(max = 65536) String testsYaml,
        @Pattern(regexp = "MANUAL|AI_MANUAL") String createdBy) {}
