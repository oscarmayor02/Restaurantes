package com.syrasas.pedidos.operacion;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public final class OperacionDtos {
    private OperacionDtos() {}

    public record ItemNuevo(
            @NotNull UUID productoId,
            @NotNull @Min(1) @Max(99) Integer cantidad,
            @Size(max = 200) String nota) {}

    /** meseroId solo lo usa el ADMIN para tomar un pedido a nombre de un mesero. */
    public record EnviarComanda(@NotEmpty List<@Valid ItemNuevo> items, UUID meseroId) {}

    public record MoverMesa(@NotNull @Min(1) Integer destino) {}

    public record NuevoDomicilio(
            @NotBlank @Size(max = 80) String cliente,
            @Size(max = 30) String telefono,
            @NotBlank @Size(max = 200) String direccion,
            @Pattern(regexp = "EFECTIVO|TARJETA|TRANSFERENCIA") String pagoPrevisto,
            @NotEmpty List<@Valid ItemNuevo> items) {}

    public record AgregarItems(@NotEmpty List<@Valid ItemNuevo> items) {}

    public record EstadoDomicilio(
            @NotNull @Pattern(regexp = "EN_CAMINO|ENTREGADO") String estado,
            UUID domiciliarioId) {}

    public record Cobrar(
            @NotNull @Pattern(regexp = "EFECTIVO|TARJETA|TRANSFERENCIA") String metodo,
            @PositiveOrZero Long propina,
            @PositiveOrZero Long recibido) {}

    public record Anular(
            @NotBlank @Size(max = 120) String motivo,
            @NotBlank @Pattern(regexp = "^[0-9]{4}$", message = "el PIN son 4 números") String pin) {}
}
