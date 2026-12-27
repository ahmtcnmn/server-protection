package com.ahmtcnmn.agent.Dto.LoginProtection;

import java.util.List;

/** Uygulama sonucu (POST /api/agent/login-protection/status). Alan adları ve sırası Manager'dakiyle aynı. */
public record DtoAgentLoginStatus(String appliedVersion, String attemptedVersion, String error, List<String> missingInclude) {}
