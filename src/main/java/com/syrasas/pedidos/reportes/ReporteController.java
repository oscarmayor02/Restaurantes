package com.syrasas.pedidos.reportes;

import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/reportes")
@PreAuthorize("hasRole('ADMIN')")
public class ReporteController {

    private final ReporteService servicio;

    public ReporteController(ReporteService servicio) {
        this.servicio = servicio;
    }

    /** periodo = dia | semana | mes. fecha opcional (AAAA-MM-DD), por defecto hoy. El cierre del día es periodo=dia. */
    @GetMapping("/resumen")
    public Map<String, Object> resumen(@RequestParam(defaultValue = "dia") String periodo,
                                       @RequestParam(required = false)
                                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        return servicio.resumen(Sesion.actual(), periodo, fecha);
    }
}
