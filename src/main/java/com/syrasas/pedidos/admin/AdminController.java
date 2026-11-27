package com.syrasas.pedidos.admin;

import com.syrasas.pedidos.seguridad.Sesion;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.admin.AdminDtos.*;

/** Todo lo de Ajustes. Solo el administrador del restaurante. */
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService admin;
    private final CartaService carta;

    public AdminController(AdminService admin, CartaService carta) {
        this.admin = admin;
        this.carta = carta;
    }

    // restaurante y mesas
    @GetMapping("/restaurante")
    public Map<String, Object> restaurante() { return admin.restaurante(Sesion.actual()); }

    @PatchMapping("/restaurante")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizar(@Valid @RequestBody CambioRestaurante d) { admin.actualizarRestaurante(Sesion.actual(), d); }

    @PutMapping("/mesas")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void mesas(@Valid @RequestBody Mesas d) { admin.mesas(Sesion.actual(), d.cantidad()); }

    // empleados
    @GetMapping("/empleados")
    public List<Map<String, Object>> empleados() { return admin.empleados(Sesion.actual()); }

    @PostMapping("/empleados")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearEmpleado(@Valid @RequestBody NuevoEmpleado d) {
        return Map.of("id", admin.crearEmpleado(Sesion.actual(), d));
    }

    @PatchMapping("/empleados/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarEmpleado(@PathVariable UUID id, @Valid @RequestBody CambioEmpleado d) {
        admin.actualizarEmpleado(Sesion.actual(), id, d);
    }

    // carta
    @GetMapping("/carta")
    public Map<String, Object> carta() { return carta.carta(Sesion.actual().restauranteId(), true); }

    @PostMapping("/carta/importar")
    public Map<String, Integer> importar(@Valid @RequestBody ImportarCarta d) { return carta.importar(Sesion.actual(), d); }

    @PostMapping("/categorias")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearCategoria(@Valid @RequestBody NuevaCategoria d) {
        return Map.of("id", carta.crearCategoria(Sesion.actual(), d));
    }

    @PatchMapping("/categorias/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarCategoria(@PathVariable UUID id, @Valid @RequestBody CambioCategoria d) {
        carta.actualizarCategoria(Sesion.actual(), id, d);
    }

    @PostMapping("/productos")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearProducto(@Valid @RequestBody NuevoProducto d) {
        return Map.of("id", carta.crearProducto(Sesion.actual(), d));
    }

    @PatchMapping("/productos/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarProducto(@PathVariable UUID id, @Valid @RequestBody CambioProducto d) {
        carta.actualizarProducto(Sesion.actual(), id, d);
    }

    @PostMapping("/notas")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearNota(@Valid @RequestBody NuevaNota d) {
        return Map.of("id", carta.crearNota(Sesion.actual(), d));
    }

    @DeleteMapping("/notas/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void borrarNota(@PathVariable UUID id) { carta.borrarNota(Sesion.actual(), id); }

    // equipos
    @PostMapping("/equipos/codigo")
    public Map<String, Object> codigo(@RequestBody(required = false) NuevoEquipoCodigo d) {
        return admin.codigoVinculacion(Sesion.actual(), d == null ? null : d.minutos());
    }

    @GetMapping("/equipos")
    public List<Map<String, Object>> equipos() { return admin.equipos(Sesion.actual()); }

    @PostMapping("/equipos/{id}/desvincular")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void desvincular(@PathVariable UUID id) { admin.desvincularEquipo(Sesion.actual(), id); }

    // bitácora
    @GetMapping("/bitacora")
    public List<Map<String, Object>> bitacora(@RequestParam(defaultValue = "100") int limite) {
        return admin.bitacora(Sesion.actual(), limite);
    }
}
