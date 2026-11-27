package com.syrasas.pedidos.seguridad;

import com.syrasas.pedidos.comun.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.UUID;

/**
 * Quién hace la petición. Sale del token: nunca del cuerpo ni de la URL,
 * así un restaurante no puede pedir datos de otro cambiando un parámetro.
 */
public record Sesion(UUID restauranteId, UUID empleadoId, String rol, String nombre, UUID equipoId) {

    public boolean esAdmin() { return "ADMIN".equals(rol); }

    public static Sesion actual() {
        Jwt j = jwt();
        String rid = j.getClaimAsString("rid");
        if (rid == null) throw new ApiException(HttpStatus.FORBIDDEN, "Esta acción es de un restaurante");
        String eq = j.getClaimAsString("eq");
        return new Sesion(UUID.fromString(rid), UUID.fromString(j.getSubject()),
                j.getClaimAsString("rol"), j.getClaimAsString("nombre"),
                eq == null ? null : UUID.fromString(eq));
    }

    /** Id del dueño de la plataforma que hace la petición. */
    public static UUID plataformaId() {
        Jwt j = jwt();
        if (!"PLATAFORMA".equals(j.getClaimAsString("rol")))
            throw new ApiException(HttpStatus.FORBIDDEN, "Solo el dueño de la plataforma");
        return UUID.fromString(j.getSubject());
    }

    private static Jwt jwt() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof JwtAuthenticationToken t) return t.getToken();
        throw new ApiException(HttpStatus.UNAUTHORIZED, "Sesión no válida");
    }
}
