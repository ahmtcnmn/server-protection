package com.ahmtcnmn.manager.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ahmtcnmn.manager.model.LoginSettings;

public interface LoginSettingsRepository extends JpaRepository<LoginSettings, Long> {
}
