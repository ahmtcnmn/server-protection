package com.ahmtcnmn.manager.dto.VirtualPatch;

import jakarta.validation.constraints.Size;

public record DtoReject(@Size(max = 512) String reason) {}
