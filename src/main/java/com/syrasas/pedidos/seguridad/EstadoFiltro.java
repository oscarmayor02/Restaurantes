package com.syrasas.pedidos.seguridad;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * En cada petición de un empleado revisa, contra la base de datos, que:
 *  - el restaurante siga activo (si no pagó y se suspendió, deja de funcionar al instante),
 *  - el empleado siga activo y con el mismo cargo del token,
 *  - el equipo desde el que entró siga vinculado.
 */
public class EstadoFiltro extends OncePerRequestFilter {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public EstadoFiltro(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private record Estado(String restaurante, boolean empleadoActivo, String rol, Boolean equipoActivo) {}

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof JwtAuthenticationToken t && t.getToken().getClaimAsString("rid") != null) {
            Jwt j = t.getToken();
            String eq = j.getClaimAsString("eq");
            Optional<Estado> e = jdbc.sql("""
                    SELECT r.estado, emp.activo, emp.rol, eq.activo AS eq_activo
                      FROM restaurante r
                      JOIN empleado emp ON emp.restaurante_id = r.id AND emp.id = :e
                      LEFT JOIN equipo eq ON eq.restaurante_id = r.id AND eq.id = CAST(:q AS uuid)
                     WHERE r.id = :r""")
                .param("r", UUID.fromString(j.getClaimAsString("rid")))
                .param("e", UUID.fromString(j.getSubject()))
                .param("q", eq == null ? null : UUID.fromString(eq))
                .query((rs, n) -> new Estado(rs.getString(1), rs.getBoolean(2), rs.getString(3),
                        (Boolean) rs.getObject(4)))
                .optional();

            String error = null;
            int codigo = 401;
            if (e.isEmpty()) {
                error = "Sesión no válida";
            } else if (!"ACTIVO".equals(e.get().restaurante()) && !"PRUEBA".equals(e.get().restaurante())) {
                error = "El servicio de este restaurante está suspendido. Comuníquese con soporte.";
                codigo = 403;
            } else if (!e.get().empleadoActivo() || !e.get().rol().equals(j.getClaimAsString("rol"))) {
                error = "Su usuario cambió. Vuelva a entrar.";
            } else if (eq != null && !Boolean.TRUE.equals(e.get().equipoActivo())) {
                error = "Este equipo fue desvinculado. Pida al administrador que lo vincule de nuevo.";
            }
            if (error != null) {
                res.setStatus(codigo);
                res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                res.setCharacterEncoding("UTF-8");
                json.writeValue(res.getWriter(), Map.of("error", error));
                return;
            }
        }
        chain.doFilter(req, res);
    }
}
