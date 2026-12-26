package com.ahmtcnmn.manager.dto.LoginProtection;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Site ekleme/güncelleme. rememberDays 1 ya da 7; boş → 1. extraPaths en fazla 20 yol. */
public record DtoLoginSiteRequest(
    @NotNull(message = "Agent seçilmeli") Long agentId,
    @NotBlank(message = "server_name boş olamaz") @Size(max = 253) String serverName,
    Boolean enabled,
    Boolean wordpressTemplate,
    @Size(max = 20, message = "En fazla 20 yol") List<String> extraPaths,
    Integer rememberDays
) {}
