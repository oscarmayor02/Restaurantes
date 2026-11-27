package com.syrasas.pedidos.auth;

import com.syrasas.pedidos.comun.Aleatorio;
import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Bitacora;
import com.syrasas.pedidos.comun.LimiteIntentos;
import com.syrasas.pedidos.seguridad.Sesion;
import com.syrasas.pedidos.seguridad.TokenService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.auth.AuthDtos.*;

/**
 * Tres formas de entrar:
 *  1. Admin con correo y clave, desde cualquier lugar.
 *  2. Vincular un equipo (tableta, PC, celular) con el código que genera el admin.
 *  3. En un equipo vinculado, el empleado toca su nombre. Solo el ADMIN pone PIN.
 */
@Service
public class AuthService {

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final LimiteIntentos limite;
    private final Bitacora bitacora;

    public AuthService(JdbcClient jdbc, PasswordEncoder encoder, TokenService tokens,
                       LimiteIntentos limite, Bitacora bitacora) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.tokens = tokens;
        this.limite = limite;
        this.bitacora = bitacora;
    }

    // ------------------------------------------------------------ 1. admin con correo
    public Map<String, Object> loginAdmin(LoginAdmin d) {
        String llave = "admin:" + d.correo().toLowerCase();
        limite.verificar(llave);
        record Fila(UUID id, UUID rid, String nombre, String hash, boolean cambiar,
                    String estado, String restaurante, String color) {}
        Fila f = jdbc.sql("""
                SELECT e.id, e.restaurante_id, e.nombre, e.clave_hash, e.debe_cambiar_clave,
                       r.estado, r.nombre, r.color_marca
                  FROM empleado e JOIN restaurante r ON r.id = e.restaurante_id
                 WHERE lower(e.correo) = lower(:c) AND e.rol = 'ADMIN' AND e.activo""")
            .param("c", d.correo())
            .query((rs, n) -> new Fila(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                    rs.getString(3), rs.getString(4), rs.getBoolean(5),
                    rs.getString(6), rs.getString(7), rs.getString(8)))
            .optional().orElse(null);
        if (f == null || !encoder.matches(d.clave(), f.hash())) {
            limite.fallo(llave);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Correo o clave incorrectos");
        }
        limite.exito(llave);
        exigirActivo(f.estado());
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("token", tokens.empleado(f.rid(), f.id(), "ADMIN", f.nombre(), null, f.cambiar()));
        r.put("nombre", f.nombre());
        r.put("rol", "ADMIN");
        r.put("debeCambiarClave", f.cambiar());
        r.put("restaurante", Map.of("id", f.rid(), "nombre", f.restaurante(), "color", f.color()));
        return r;
    }

    @Transactional
    public Map<String, Object> cambiarClave(Sesion s, CambioClave d) {
        if (!s.esAdmin()) throw new ApiException(HttpStatus.FORBIDDEN, "Solo los administradores tienen clave");
        String hash = jdbc.sql("SELECT clave_hash FROM empleado WHERE id = :id AND restaurante_id = :r")
            .param("id", s.empleadoId()).param("r", s.restauranteId())
            .query(String.class).single();
        if (!encoder.matches(d.actual(), hash)) throw new ApiException(HttpStatus.UNAUTHORIZED, "La clave actual no es correcta");
        jdbc.sql("""
                UPDATE empleado SET clave_hash = :h, debe_cambiar_clave = FALSE,
                       pin_hash = COALESCE(:p, pin_hash)
                 WHERE id = :id""")
            .param("h", encoder.encode(d.nueva()))
            .param("p", d.nuevoPin() == null ? null : encoder.encode(d.nuevoPin()))
            .param("id", s.empleadoId()).update();
        bitacora.empleado(s, "CLAVE_CAMBIADA", Map.of());
        return Map.of("token", tokens.empleado(s.restauranteId(), s.empleadoId(), s.rol(), s.nombre(),
                s.equipoId(), false));
    }

    // ------------------------------------------------------------ 2. vincular equipo
    @Transactional
    public Map<String, Object> vincular(Vincular d, String ip) {
        String llave = "vincular:" + ip;
        limite.verificar(llave);
        record Codigo(UUID rid, UUID creadoPor) {}
        Codigo c = jdbc.sql("""
                SELECT restaurante_id, creado_por FROM codigo_vinculacion
                 WHERE codigo = :c AND usado_en IS NULL AND expira_en > now()
                 FOR UPDATE""")
            .param("c", d.codigo())
            .query((rs, n) -> new Codigo(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
            .optional().orElse(null);
        if (c == null) {
            limite.fallo(llave);
            throw ApiException.invalido("El código no existe o ya venció. Pida uno nuevo al administrador.");
        }
        limite.exito(llave);
        Map<String, Object> rest = restaurante(c.rid());
        exigirActivo((String) rest.get("estado"));

        String token = Aleatorio.token();
        UUID equipoId = jdbc.sql("""
                INSERT INTO equipo (restaurante_id, nombre, token_hash, vinculado_por)
                VALUES (:r, :n, :h, :p) RETURNING id""")
            .param("r", c.rid()).param("n", d.nombre()).param("h", Aleatorio.sha256(token))
            .param("p", c.creadoPor())
            .query(UUID.class).single();
        jdbc.sql("UPDATE codigo_vinculacion SET usado_en = now() WHERE codigo = :c").param("c", d.codigo()).update();
        bitacora.registrar(c.rid(), "EMPLEADO", c.creadoPor(), "EQUIPO_VINCULADO",
                Map.of("equipo", d.nombre()));

        rest.remove("estado");
        return Map.of("equipoToken", token, "equipoId", equipoId, "restaurante", rest);
    }

    // ------------------------------------------------------------ 3. entrar en un equipo
    private record Equipo(UUID id, UUID rid) {}

    private Equipo equipo(String token) {
        if (token == null || token.isBlank()) throw new ApiException(HttpStatus.UNAUTHORIZED, "Este equipo no está vinculado");
        Equipo e = jdbc.sql("SELECT id, restaurante_id FROM equipo WHERE token_hash = :h AND activo")
            .param("h", Aleatorio.sha256(token))
            .query((rs, n) -> new Equipo(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
            .optional()
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                    "Este equipo fue desvinculado. Pida al administrador un código nuevo."));
        jdbc.sql("UPDATE equipo SET ultimo_uso = now() WHERE id = :id").param("id", e.id()).update();
        return e;
    }

    /** Pantalla "¿Quién va a usar este equipo?": restaurante y lista de nombres. */
    public Map<String, Object> quienes(String equipoToken) {
        Equipo e = equipo(equipoToken);
        Map<String, Object> rest = restaurante(e.rid());
        exigirActivo((String) rest.remove("estado"));
        List<Map<String, Object>> empleados = jdbc.sql("""
                SELECT id, nombre, rol FROM empleado
                 WHERE restaurante_id = :r AND activo
                 ORDER BY CASE rol WHEN 'ADMIN' THEN 0 ELSE 1 END, nombre""")
            .param("r", e.rid()).query().listOfRows();
        return Map.of("restaurante", rest, "empleados", empleados);
    }

    public Map<String, Object> entrar(String equipoToken, Entrar d) {
        Equipo e = equipo(equipoToken);
        exigirActivo((String) restaurante(e.rid()).get("estado"));
        record Emp(String nombre, String rol, String pinHash) {}
        Emp emp = jdbc.sql("SELECT nombre, rol, pin_hash FROM empleado WHERE id = :id AND restaurante_id = :r AND activo")
            .param("id", d.empleadoId()).param("r", e.rid())
            .query((rs, n) -> new Emp(rs.getString(1), rs.getString(2), rs.getString(3)))
            .optional().orElseThrow(() -> ApiException.noEncontrado("El empleado"));

        if ("ADMIN".equals(emp.rol())) {
            String llave = "pin:" + d.empleadoId();
            limite.verificar(llave);
            if (d.pin() == null || !encoder.matches(d.pin(), emp.pinHash())) {
                limite.fallo(llave);
                throw new ApiException(HttpStatus.UNAUTHORIZED, "PIN incorrecto");
            }
            limite.exito(llave);
        }
        String token = tokens.empleado(e.rid(), d.empleadoId(), emp.rol(), emp.nombre(), e.id(), false);
        return Map.of("token", token, "nombre", emp.nombre(), "rol", emp.rol());
    }

    // ------------------------------------------------------------ apoyo
    private Map<String, Object> restaurante(UUID rid) {
        return jdbc.sql("""
                SELECT id, nombre, color_marca AS color, propina_pct AS "propinaPct", estado
                  FROM restaurante WHERE id = :r""")
            .param("r", rid).query().singleRow();
    }

    private static void exigirActivo(String estado) {
        if (!"ACTIVO".equals(estado) && !"PRUEBA".equals(estado))
            throw new ApiException(HttpStatus.FORBIDDEN, "El servicio de este restaurante está suspendido. Comuníquese con soporte.");
    }
}
