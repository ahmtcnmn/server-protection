package com.ahmtcnmn.manager.dto.TrustedIp;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Panelden süreli kısmi güven. durationHours boş → 24 saat; en fazla 7 gün (Madde 18 kararı). */
public record DtoTrustedIpRequest(
    @NotBlank(message = "IP boş olamaz")
    String ip,

    @Min(value = 1, message = "Süre en az 1 saat olmalı")
    @Max(value = 168, message = "Süre en fazla 7 gün (168 saat) olabilir")
    Integer durationHours,

    @Size(max = 255, message = "Açıklama en fazla 255 karakter olabilir")
    String reason
) {}
