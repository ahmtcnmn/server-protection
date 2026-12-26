package com.ahmtcnmn.manager.dto.LoginProtection;

import jakarta.validation.constraints.NotBlank;

/** Parola yalnız bu istekte gelir; hash'lenir, hiçbir yerde saklanmaz ya da gösterilmez. */
public record DtoLoginUserRequest(
    @NotBlank(message = "Kullanıcı adı boş olamaz") String username,
    @NotBlank(message = "Parola boş olamaz") String password
) {
    @Override
    public String toString() {
        return "DtoLoginUserRequest[username=" + username + ", password=***]";
    }
}
