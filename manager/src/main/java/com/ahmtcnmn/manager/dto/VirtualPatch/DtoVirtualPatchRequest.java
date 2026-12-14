package com.ahmtcnmn.manager.dto.VirtualPatch;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Bir zafiyet için sanal yama talebi. */
public record DtoVirtualPatchRequest(@NotBlank @Size(max = 64) String vulnerabilityId) {}
