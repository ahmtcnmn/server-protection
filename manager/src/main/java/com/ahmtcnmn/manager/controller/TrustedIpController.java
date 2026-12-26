package com.ahmtcnmn.manager.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.dto.TrustedIp.DtoTrustedIpRequest;
import com.ahmtcnmn.manager.dto.TrustedIp.DtoTrustedIpResponse;
import com.ahmtcnmn.manager.service.TrustedIpService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/** Panel: kısmi güvenilir IP'ler (JWT; Madde 18b). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/trusted-ips")
public class TrustedIpController {

    private final TrustedIpService trustedIpService;

    @GetMapping
    public List<DtoTrustedIpResponse> list() {
        return trustedIpService.list();
    }

    @PostMapping
    public DtoTrustedIpResponse add(@Valid @RequestBody DtoTrustedIpRequest request, Authentication auth) {
        return trustedIpService.addManual(request, auth.getName());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> remove(@PathVariable Long id, Authentication auth) {
        trustedIpService.remove(id, auth.getName());
        return ResponseEntity.noContent().build();
    }
}
