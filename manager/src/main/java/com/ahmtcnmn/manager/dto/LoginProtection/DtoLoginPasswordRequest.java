package com.ahmtcnmn.manager.dto.LoginProtection;

import jakarta.validation.constraints.NotBlank;

public record DtoLoginPasswordRequest(@NotBlank(message = "Parola boş olamaz") String password) {
    @Override
    public String toString() {
        return "DtoLoginPasswordRequest[password=***]";
    }
}
