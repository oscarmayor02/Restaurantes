package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.admin.CartaService;
import com.syrasas.pedidos.seguridad.Sesion;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.operacion.OperacionDtos.*;

/** El día a día del restaurante: salón, cocina, domicilios y caja. */
@RestController
@RequestMapping("/api")
public class OperacionController {

    private final CartaService carta;
    private final SalonService salon;
    private final CocinaService cocina;
    private final DomicilioService domicilios;
    private final CajaService caja;

    public OperacionController(CartaService carta, SalonService salon, CocinaService cocina,
                               DomicilioService domicilios, CajaService caja) {
        this.carta = carta;
        this.salon = salon;
        this.cocina = cocina;
        this.domicilios = domicilios;
        this.caja = caja;
    }

    @GetMapping("/yo")
    public Sesion yo() { return Sesion.actual(); }

    @GetMapping("/carta")
    public Map<String, Object> carta() { return carta.carta(Sesion.actual().restauranteId(), false); }

    // ------------------------------------------------------------ salón
    @GetMapping("/salon")
    @PreAuthorize("hasAnyRole('MESERO','CAJA','ADMIN')")
    public List<Map<String, Object>> salon() { return salon.salon(Sesion.actual()); }

    @GetMapping("/salon/mesas/{numero}")
    @PreAuthorize("hasAnyRole('MESERO','CAJA','ADMIN')")
    public Map<String, Object> mesa(@PathVariable int numero) { return salon.mesa(Sesion.actual(), numero); }

    @PostMapping("/salon/mesas/{numero}/comandas")
    @PreAuthorize("hasAnyRole('MESERO','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> enviar(@PathVariable int numero, @Valid @RequestBody EnviarComanda d) {
        return salon.enviarComanda(Sesion.actual(), numero, d);
    }

    @PostMapping("/salon/mesas/{numero}/mover")
    @PreAuthorize("hasAnyRole('MESERO','ADMIN')")
    public Map<String, Object> mover(@PathVariable int numero, @Valid @RequestBody MoverMesa d) {
        return salon.mover(Sesion.actual(), numero, d.destino());
    }

    @GetMapping("/salon/avisos")
    @PreAuthorize("hasAnyRole('MESERO','ADMIN')")
    public List<Map<String, Object>> avisos() { return salon.avisos(Sesion.actual()); }

    @PostMapping("/salon/comandas/{id}/entregada")
    @PreAuthorize("hasAnyRole('MESERO','ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void entregada(@PathVariable UUID id) { salon.entregada(Sesion.actual(), id); }

    // ------------------------------------------------------------ cocina
    @GetMapping("/cocina")
    @PreAuthorize("hasAnyRole('COCINA','ADMIN')")
    public List<Map<String, Object>> cocina() { return cocina.pendientes(Sesion.actual()); }

    @PostMapping("/cocina/comandas/{id}/lista")
    @PreAuthorize("hasAnyRole('COCINA','ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void lista(@PathVariable UUID id) { cocina.lista(Sesion.actual(), id); }

    @PostMapping("/cocina/comandas/{id}/deshacer")
    @PreAuthorize("hasAnyRole('COCINA','ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deshacer(@PathVariable UUID id) { cocina.deshacer(Sesion.actual(), id); }

    // ------------------------------------------------------------ domicilios
    @GetMapping("/domicilios")
    @PreAuthorize("hasAnyRole('CAJA','DOMICILIARIO','ADMIN')")
    public List<Map<String, Object>> domicilios() { return domicilios.listar(Sesion.actual()); }

    @PostMapping("/domicilios")
    @PreAuthorize("hasAnyRole('CAJA','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> nuevoDomicilio(@Valid @RequestBody NuevoDomicilio d) {
        return domicilios.crear(Sesion.actual(), d);
    }

    @PostMapping("/domicilios/{id}/comandas")
    @PreAuthorize("hasAnyRole('CAJA','ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> agregar(@PathVariable UUID id, @Valid @RequestBody AgregarItems d) {
        return domicilios.agregar(Sesion.actual(), id, d);
    }

    @PostMapping("/domicilios/{id}/estado")
    @PreAuthorize("hasAnyRole('CAJA','DOMICILIARIO','ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void estado(@PathVariable UUID id, @Valid @RequestBody EstadoDomicilio d) {
        domicilios.cambiarEstado(Sesion.actual(), id, d);
    }

    // ------------------------------------------------------------ caja
    @GetMapping("/caja/cuentas")
    @PreAuthorize("hasAnyRole('CAJA','ADMIN')")
    public List<Map<String, Object>> cuentas() { return caja.cuentas(Sesion.actual()); }

    @PostMapping("/caja/pedidos/{id}/cobrar")
    @PreAuthorize("hasAnyRole('CAJA','ADMIN')")
    public Map<String, Object> cobrar(@PathVariable UUID id, @Valid @RequestBody Cobrar d) {
        return caja.cobrar(Sesion.actual(), id, d);
    }

    @GetMapping("/caja/recibos/{numero}")
    @PreAuthorize("hasAnyRole('CAJA','ADMIN')")
    public Map<String, Object> recibo(@PathVariable long numero) { return caja.recibo(Sesion.actual(), numero); }

    /** Pide PIN de administrador. El mesero también puede pedirlo desde el salón. */
    @PostMapping("/items/{id}/anular")
    @PreAuthorize("hasAnyRole('CAJA','MESERO','ADMIN')")
    public Map<String, Object> anular(@PathVariable UUID id, @Valid @RequestBody Anular d) {
        return caja.anular(Sesion.actual(), id, d);
    }
}
