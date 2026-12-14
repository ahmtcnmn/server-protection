package com.ahmtcnmn.manager.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.dto.VirtualPatch.DtoReject;
import com.ahmtcnmn.manager.dto.VirtualPatch.DtoVirtualPatch;
import com.ahmtcnmn.manager.dto.VirtualPatch.DtoVirtualPatchDraft;
import com.ahmtcnmn.manager.dto.VirtualPatch.DtoVirtualPatchRequest;
import com.ahmtcnmn.manager.service.VirtualPatch.VirtualPatchService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * Panel (JWT): sanal yama yaşam döngüsü (Madde 17.6). Talep ve taslak her kullanıcıya açık; onay, engellemeye geçiş,
 * ret ve kaldırma yalnız ADMIN.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/virtual-patches")
public class VirtualPatchController {

    private final VirtualPatchService service;

    @GetMapping
    public List<DtoVirtualPatch> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public DtoVirtualPatch get(@PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping
    public DtoVirtualPatch request(@Valid @RequestBody DtoVirtualPatchRequest body, Authentication auth) {
        return service.request(body.vulnerabilityId(), auth.getName());
    }

    /** Talep paketi (Markdown): kullanıcı kendi asistanına verir. */
    @GetMapping(value = "/{id}/request-package", produces = MediaType.TEXT_MARKDOWN_VALUE + ";charset=UTF-8")
    public String requestPackage(@PathVariable Long id) {
        return service.requestPackage(id);
    }

    @PutMapping("/{id}/draft")
    public DtoVirtualPatch draft(@PathVariable Long id, @Valid @RequestBody DtoVirtualPatchDraft body, Authentication auth) {
        return service.submitDraft(id, body.yaml(), body.testsYaml(), body.createdBy() == null ? "AI_MANUAL" : body.createdBy(), auth.getName());
    }

    @PostMapping("/{id}/draft/generate")
    public DtoVirtualPatch generate(@PathVariable Long id, Authentication auth) {
        return service.generateDraft(id, auth.getName());
    }

    @GetMapping("/capabilities")
    public Map<String, Object> capabilities() {
        return Map.of("apiDraft", service.apiDraftAvailable());
    }

    @PostMapping("/{id}/approve")
    public DtoVirtualPatch approve(@PathVariable Long id, Authentication auth) {
        return service.approve(id, auth.getName(), isAdmin(auth));
    }

    @PostMapping("/{id}/enforce")
    public DtoVirtualPatch enforce(@PathVariable Long id, Authentication auth) {
        return service.enforce(id, auth.getName(), isAdmin(auth));
    }

    @PostMapping("/{id}/reject")
    public DtoVirtualPatch reject(@PathVariable Long id, @Valid @RequestBody(required = false) DtoReject body, Authentication auth) {
        return service.reject(id, body == null ? null : body.reason(), auth.getName(), isAdmin(auth));
    }

    @PostMapping("/{id}/retire")
    public DtoVirtualPatch retire(@PathVariable Long id, Authentication auth) {
        return service.retire(id, auth.getName(), isAdmin(auth));
    }

    private static boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ADMIN") || a.getAuthority().equals("ROLE_ADMIN"));
    }
}
