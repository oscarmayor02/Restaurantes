package com.syrasas.pedidos.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class AdminDtos {
    private AdminDtos() {}

    public static final String ROLES = "ADMIN|MESERO|COCINA|CAJA|DOMICILIARIO";

    public record CambioRestaurante(
            @Size(min = 1, max = 80) String nombre,
            @DecimalMin("0") @DecimalMax("30") BigDecimal propinaPct,
            @Pattern(regexp = "^#[0-9A-Fa-f]{6}$", message = "color en formato #RRGGBB") String colorMarca,
            String nit, String direccion, String telefono) {}

    public record Mesas(@NotNull @Min(1) @Max(200) Integer cantidad) {}

    public record NuevoEmpleado(
            @NotBlank @Size(max = 60) String nombre,
            @NotNull @Pattern(regexp = ROLES) String rol,
            @Email String correo,
            @Size(min = 8, message = "mínimo 8 caracteres") String clave,
            @Pattern(regexp = "^[0-9]{4}$", message = "el PIN son 4 números") String pin) {}

    public record CambioEmpleado(
            @Size(min = 1, max = 60) String nombre,
            @Pattern(regexp = ROLES) String rol,
            Boolean activo,
            @Email String correo,
            @Size(min = 8, message = "mínimo 8 caracteres") String clave,
            @Pattern(regexp = "^[0-9]{4}$", message = "el PIN son 4 números") String pin) {}

    public record NuevaCategoria(@NotBlank @Size(max = 60) String nombre, Integer orden) {}

    public record CambioCategoria(@Size(min = 1, max = 60) String nombre, Integer orden, Boolean activa) {}

    public record NuevoProducto(
            @NotNull UUID categoriaId,
            @NotBlank @Size(max = 80) String nombre,
            String descripcion,
            @NotNull @PositiveOrZero Long precio,
            Integer orden) {}

    public record CambioProducto(
            UUID categoriaId,
            @Size(min = 1, max = 80) String nombre,
            String descripcion,
            @PositiveOrZero Long precio,
            Integer orden,
            Boolean activo) {}

    public record NuevaNota(UUID categoriaId, @NotBlank @Size(max = 40) String texto) {}

    /** Para cargar una carta completa de una vez (por ejemplo al dar de alta un restaurante). */
    public record ImportarCarta(@NotEmpty List<@Valid CategoriaImportada> categorias,
                                List<@NotBlank String> notasGenerales) {}

    public record CategoriaImportada(@NotBlank String nombre,
                                     @NotNull List<@Valid ProductoImportado> productos,
                                     List<@NotBlank String> notas) {}

    public record ProductoImportado(@NotBlank String nombre, String descripcion,
                                    @NotNull @PositiveOrZero Long precio) {}

    public record NuevoEquipoCodigo(Integer minutos) {}
}
