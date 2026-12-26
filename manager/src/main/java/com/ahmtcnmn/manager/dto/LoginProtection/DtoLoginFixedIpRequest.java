package com.ahmtcnmn.manager.dto.LoginProtection;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DtoLoginFixedIpRequest(
    @NotBlank(message = "IP ya da CIDR boş olamaz") String value,
    @Size(max = 255, message = "Açıklama en fazla 255 karakter olabilir") String reason
) {}
