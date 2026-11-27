package com.syrasas.pedidos.plataforma;

import com.syrasas.pedidos.seguridad.Sesion;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.plataforma.PlataformaDtos.*;

/** Panel del dueño del software: restaurantes, planes y cobros. */
@RestController
@RequestMapping("/api/plataforma")
public class PlataformaController {

    private final PlataformaService servicio;

    public PlataformaController(PlataformaService servicio) {
        this.servicio = servicio;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody Login d) {
        return servicio.login(d);
    }

    @GetMapping("/restaurantes")
    public List<Map<String, Object>> restaurantes() {
        return servicio.restaurantes();
    }

    @PostMapping("/restaurantes")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crear(@Valid @RequestBody NuevoRestaurante d) {
        return servicio.crearRestaurante(d, Sesion.plataformaId());
    }

    @PatchMapping("/restaurantes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizar(@PathVariable UUID id, @Valid @RequestBody CambioRestaurante d) {
        servicio.actualizarRestaurante(id, d, Sesion.plataformaId());
    }

    @PostMapping("/restaurantes/{id}/restablecer-admin")
    public Map<String, Object> restablecer(@PathVariable UUID id) {
        return servicio.restablecerAdmin(id, Sesion.plataformaId());
    }

    @GetMapping("/planes")
    public List<Map<String, Object>> planes() {
        return servicio.planes();
    }

    @PostMapping("/planes")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearPlan(@Valid @RequestBody NuevoPlan d) {
        return Map.of("id", servicio.crearPlan(d));
    }

    @GetMapping("/cobros")
    public List<Map<String, Object>> cobros(@RequestParam(required = false) String estado) {
        return servicio.cobros(estado);
    }

    @PostMapping("/cobros/generar")
    public Map<String, Object> generar(@Valid @RequestBody GenerarMensualidades d) {
        return Map.of("creados", servicio.generarMensualidades(d.periodo()));
    }

    @PostMapping("/cobros")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> crearCobro(@Valid @RequestBody NuevoCobro d) {
        return Map.of("id", servicio.crearCobro(d));
    }

    @PostMapping("/cobros/{id}/pagado")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pagado(@PathVariable UUID id) {
        servicio.marcarPagado(id);
    }
}
