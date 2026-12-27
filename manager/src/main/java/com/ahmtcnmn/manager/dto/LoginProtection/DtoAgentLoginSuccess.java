package com.ahmtcnmn.manager.dto.LoginProtection;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Agent korunan yolda doğru giriş gördü (Madde 18d): IP siteye ayarlanan süre kadar kısmi güvenilir olur. */
public record DtoAgentLoginSuccess(
    @NotBlank @Size(max = 253) String serverName,
    @NotBlank @Size(max = 64) String ip
) {}
