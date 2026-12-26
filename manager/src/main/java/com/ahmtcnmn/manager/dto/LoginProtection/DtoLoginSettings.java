package com.ahmtcnmn.manager.dto.LoginProtection;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Global deneme hakkı: login-bruteforce kuralının eşiği (pencere kuralın window'u). */
public record DtoLoginSettings(
    @NotNull @Min(value = 1, message = "Deneme hakkı en az 1") @Max(value = 20, message = "Deneme hakkı en fazla 20")
    Integer maxAttempts
) {}
