package com.ahmtcnmn.manager.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginFixedIpRequest;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginPasswordRequest;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginSettings;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginSiteRequest;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginSiteResponse;
import com.ahmtcnmn.manager.dto.LoginProtection.DtoLoginUserRequest;
import com.ahmtcnmn.manager.service.LoginProtection.LoginProtectionService;
import com.ahmtcnmn.manager.service.LoginProtection.LoginSettingsCache;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Panel: giriş koruması (Basic Auth) siteleri, kullanıcıları, sabit IP'leri ve global deneme hakkı (JWT; Madde 18c). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/login-protection")
public class LoginProtectionController {

    private final LoginProtectionService service;
    private final LoginSettingsCache settings;

    @GetMapping("/settings")
    public DtoLoginSettings getSettings() {
        return new DtoLoginSettings(settings.maxAttempts());
    }

    @PutMapping("/settings")
    public DtoLoginSettings updateSettings(@Valid @RequestBody DtoLoginSettings request, Authentication auth) {
        int v = settings.update(request.maxAttempts());
        ColorLogger.info("Giriş koruması deneme hakkı: " + v + " (" + auth.getName() + ")");
        return new DtoLoginSettings(v);
    }

    @GetMapping("/sites")
    public List<DtoLoginSiteResponse> list() {
        return service.list();
    }

    @PostMapping("/sites")
    public DtoLoginSiteResponse create(@Valid @RequestBody DtoLoginSiteRequest request, Authentication auth) {
        return service.create(request, auth.getName());
    }

    @PutMapping("/sites/{id}")
    public DtoLoginSiteResponse update(@PathVariable Long id, @Valid @RequestBody DtoLoginSiteRequest request, Authentication auth) {
        return service.update(id, request, auth.getName());
    }

    @DeleteMapping("/sites/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Authentication auth) {
        service.delete(id, auth.getName());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/sites/{id}/users")
    public DtoLoginSiteResponse addUser(@PathVariable Long id, @Valid @RequestBody DtoLoginUserRequest request, Authentication auth) {
        return service.addUser(id, request, auth.getName());
    }

    @PutMapping("/sites/{id}/users/{userId}/password")
    public DtoLoginSiteResponse changePassword(@PathVariable Long id, @PathVariable Long userId,
                                               @Valid @RequestBody DtoLoginPasswordRequest request, Authentication auth) {
        return service.changePassword(id, userId, request.password(), auth.getName());
    }

    @DeleteMapping("/sites/{id}/users/{userId}")
    public DtoLoginSiteResponse removeUser(@PathVariable Long id, @PathVariable Long userId, Authentication auth) {
        return service.removeUser(id, userId, auth.getName());
    }

    @PostMapping("/sites/{id}/fixed-ips")
    public DtoLoginSiteResponse addFixedIp(@PathVariable Long id, @Valid @RequestBody DtoLoginFixedIpRequest request, Authentication auth) {
        return service.addFixedIp(id, request, auth.getName());
    }

    @DeleteMapping("/sites/{id}/fixed-ips/{fixedIpId}")
    public DtoLoginSiteResponse removeFixedIp(@PathVariable Long id, @PathVariable Long fixedIpId, Authentication auth) {
        return service.removeFixedIp(id, fixedIpId, auth.getName());
    }
}
