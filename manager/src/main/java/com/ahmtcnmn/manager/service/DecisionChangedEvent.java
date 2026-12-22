package com.ahmtcnmn.manager.service;

/**
 * decision_changes günlüğüne yeni kayıt yazıldı (karar oluştu, uzadı ya da kaldırıldı).
 * DecisionStreamNotifier bunu transaction commit edildikten sonra alır ve bekleyen long-poll isteklerini uyandırır (Madde 16.5).
 */
public record DecisionChangedEvent(Long changeId) {}
