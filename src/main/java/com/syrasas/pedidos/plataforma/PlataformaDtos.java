package com.syrasas.pedidos.plataforma;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import java.time.YearMonth;
import java.util.UUID;

public final class PlataformaDtos {
    private PlataformaDtos() {}

    public record Login(@NotBlank @Email String correo, @NotBlank String clave) {}

    public record NuevoRestaurante(
            @NotBlank String nombre,
            @NotBlank @Pattern(regexp = "^[a-zA-Z0-9-]{2,40}$", message = "solo letras, números y guiones") String codigo,
            @Pattern(regexp = "PRUEBA|ACTIVO") String estado,
            UUID planId,
            @NotNull @PositiveOrZero Long mensualidad,
            @Min(1) @Max(28) Integer diaCobro,
            @Min(1) @Max(200) Integer mesas,
            @NotBlank String adminNombre,
            @NotBlank @Email String adminCorreo) {}

    public record CambioRestaurante(
            String nombre,
            @Pattern(regexp = "PRUEBA|ACTIVO|SUSPENDIDO|CANCELADO") String estado,
            @PositiveOrZero Long mensualidad,
            @Min(1) @Max(28) Integer diaCobro,
            UUID planId) {}

    public record NuevoPlan(@NotBlank String nombre, @NotNull @PositiveOrZero Long mensualidad, Integer maxEquipos) {}

    public record NuevoCobro(
            @NotNull UUID restauranteId,
            YearMonth periodo,
            @NotNull @Pattern(regexp = "MENSUALIDAD|IMPLEMENTACION|OTRO") String concepto,
            @NotNull @PositiveOrZero Long valor,
            String nota) {}

    public record GenerarMensualidades(@NotNull YearMonth periodo) {}
}
