package com.syrasas.pedidos.auth;

import com.syrasas.pedidos.seguridad.Sesion;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static com.syrasas.pedidos.auth.AuthDtos.*;

@RestController
public class AuthController {

    /** Cabecera con el token que el equipo guardó al vincularse. */
    public static final String CABECERA_EQUIPO = "X-Equipo";

    private final AuthService servicio;

    public AuthController(AuthService servicio) {
        this.servicio = servicio;
    }

    @PostMapping("/api/auth/admin")
    public Map<String, Object> loginAdmin(@Valid @RequestBody LoginAdmin d) {
        return servicio.loginAdmin(d);
    }

    @PostMapping("/api/auth/cambiar-clave")
    public Map<String, Object> cambiarClave(@Valid @RequestBody CambioClave d) {
        return servicio.cambiarClave(Sesion.actual(), d);
    }

    @PostMapping("/api/equipos/vincular")
    public Map<String, Object> vincular(@Valid @RequestBody Vincular d, HttpServletRequest req) {
        return servicio.vincular(d, req.getRemoteAddr());
    }

    @GetMapping("/api/equipos/quienes")
    public Map<String, Object> quienes(@RequestHeader(value = CABECERA_EQUIPO, required = false) String equipo) {
        return servicio.quienes(equipo);
    }

    @PostMapping("/api/equipos/entrar")
    public Map<String, Object> entrar(@RequestHeader(value = CABECERA_EQUIPO, required = false) String equipo,
                                      @Valid @RequestBody Entrar d) {
        return servicio.entrar(equipo, d);
    }
}
