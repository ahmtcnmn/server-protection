package com.ahmtcnmn.manager.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ahmtcnmn.manager.model.Notification;
import com.ahmtcnmn.manager.service.Notification.NotificationService;

import lombok.RequiredArgsConstructor;

/** Panel (JWT): gönderilen bildirimler (P1 bulgu, günlük özet, sanal yama olayları), en yeni önce. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    @GetMapping
    public Page<Notification> list(Pageable pageable) {
        return notificationService.list(pageable);
    }
}
