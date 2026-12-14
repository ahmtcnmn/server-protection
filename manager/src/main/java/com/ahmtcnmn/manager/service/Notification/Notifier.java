package com.ahmtcnmn.manager.service.Notification;

/** Bildirim kanalı (Madde 17.5 / Madde 13). Başarısızsa false döner, istisna fırlatmaz. */
public interface Notifier {

    String name();

    boolean enabled();

    boolean send(String title, String body);
}
