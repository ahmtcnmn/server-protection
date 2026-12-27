package com.ahmtcnmn.manager.dto.LoginProtection;

import java.util.List;

import jakarta.validation.constraints.Size;

/**
 * Agent'ın uygulama sonucu (POST /api/agent/login-protection/status). appliedVersion null → hiç uygulanamadı.
 * error: nginx -t çıktısı ya da doğrulama hatası (kısaltılmış). missingInclude: vhost'unda include satırı bulunmayan siteler.
 */
public record DtoAgentLoginStatus(
    @Size(max = 64) String appliedVersion,
    @Size(max = 64) String attemptedVersion,
    @Size(max = 2000) String error,
    @Size(max = 100) List<@Size(max = 253) String> missingInclude
) {}
