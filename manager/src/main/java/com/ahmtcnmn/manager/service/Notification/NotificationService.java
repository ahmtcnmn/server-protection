package com.ahmtcnmn.manager.service.Notification;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.ahmtcnmn.manager.Libs.ColorLogger;
import com.ahmtcnmn.manager.model.Notification;
import com.ahmtcnmn.manager.repository.NotificationRepository;

import lombok.RequiredArgsConstructor;

/**
 * Kuruma bildirim (Madde 17.5): her bildirim notifications tablosuna yazılır (panelde listelenir), Manager loguna düşer
 * ve açık kanallardan (webhook) gönderilir. E-posta Madde 13'te eklenecek kanal.
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final List<Notifier> notifiers;
    private final NotificationRepository repository;

    public Notification send(String type, String title, String body) {
        List<String> channels = new ArrayList<>(List.of("log"));
        boolean delivered = false;
        ColorLogger.warn("[BİLDİRİM] " + title);
        for (Notifier n : notifiers) {
            if (!n.enabled()) continue;
            boolean ok = n.send(title, body);
            channels.add(n.name() + (ok ? "" : "!"));
            delivered |= ok;
        }
        Notification row = new Notification();
        row.setType(type);
        row.setTitle(title.length() > 255 ? title.substring(0, 255) : title);
        row.setBody(body);
        row.setChannels(String.join(",", channels));
        row.setDelivered(delivered);
        row.setCreatedAt(Instant.now());
        return repository.save(row);
    }

    public Page<Notification> list(Pageable pageable) {
        return repository.findAllByOrderByIdDesc(pageable);
    }
}
