package com.ahmtcnmn.agent.Dto.Heartbeat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Manager'ın RootEntity sarmalı: { result, messages, data: { rulesVersion, inventoryRequested } }. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DtoHeartbeatResponse(Data data) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Data(String rulesVersion, boolean inventoryRequested, String loginProtectionVersion) {}

    /** Bu Agent'ın giriş koruması ayar sürümü (Madde 18d); eski Manager'da yoktur (null). */
    public String loginProtectionVersion() {
        return data == null ? null : data.loginProtectionVersion();
    }

    public String rulesVersion() {
        return data == null ? null : data.rulesVersion();
    }

    /** Manager'daki son envanter Agent'ınkinden farklı (ya da hiç yok): envanter gönderilmeli. */
    public boolean inventoryRequested() {
        return data != null && data.inventoryRequested();
    }
}
