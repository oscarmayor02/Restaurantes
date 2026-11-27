package com.syrasas.pedidos.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class AuthDtos {
    private AuthDtos() {}

    public record LoginAdmin(@NotBlank @Email String correo, @NotBlank String clave) {}

    public record CambioClave(
            @NotBlank String actual,
            @NotBlank @Size(min = 8, message = "mínimo 8 caracteres") String nueva,
            @Pattern(regexp = "^[0-9]{4}$", message = "el PIN son 4 números") String nuevoPin) {}

    public record Vincular(
            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "el código son 6 números") String codigo,
            @NotBlank @Size(max = 60) String nombre) {}

    public record Entrar(@NotNull UUID empleadoId, String pin) {}
}
