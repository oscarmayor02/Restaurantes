package com.syrasas.pedidos.admin;

import com.syrasas.pedidos.comun.Aleatorio;
import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Bitacora;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.admin.AdminDtos.*;

/** Configuración del restaurante, mesas, empleados y equipos. Solo ADMIN. */
@Service
public class AdminService {

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final Bitacora bitacora;
    private final Eventos eventos;

    public AdminService(JdbcClient jdbc, PasswordEncoder encoder, Bitacora bitacora, Eventos eventos) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.bitacora = bitacora;
        this.eventos = eventos;
    }

    // ------------------------------------------------------------ restaurante
    public Map<String, Object> restaurante(Sesion s) {
        return jdbc.sql("""
                SELECT r.id, r.nombre, r.codigo, r.estado, r.propina_pct AS "propinaPct",
                       r.color_marca AS "colorMarca", r.nit, r.direccion, r.telefono,
                       (SELECT count(*) FROM mesa m WHERE m.restaurante_id = r.id AND m.activa) AS mesas
                  FROM restaurante r WHERE r.id = :r""")
            .param("r", s.restauranteId()).query().singleRow();
    }

    @Transactional
    public void actualizarRestaurante(Sesion s, CambioRestaurante d) {
        jdbc.sql("""
                UPDATE restaurante SET
                  nombre      = COALESCE(:nombre, nombre),
                  propina_pct = COALESCE(:propina, propina_pct),
                  color_marca = COALESCE(:color, color_marca),
                  nit         = COALESCE(:nit, nit),
                  direccion   = COALESCE(:dir, direccion),
                  telefono    = COALESCE(:tel, telefono)
                WHERE id = :r""")
            .param("nombre", d.nombre()).param("propina", d.propinaPct()).param("color", d.colorMarca())
            .param("nit", d.nit()).param("dir", d.direccion()).param("tel", d.telefono())
            .param("r", s.restauranteId()).update();
        bitacora.empleado(s, "RESTAURANTE_ACTUALIZADO", Map.of());
        eventos.enviar(s.restauranteId(), "restaurante", Map.of(), "salon", "caja", "admin");
    }

    /** Deja activas las mesas 1..cantidad. No deja quitar una mesa con cuenta abierta. */
    @Transactional
    public void mesas(Sesion s, int cantidad) {
        List<Integer> ocupadas = jdbc.sql("""
                SELECT m.numero FROM mesa m
                  JOIN pedido p ON p.mesa_id = m.id AND p.estado = 'ABIERTO'
                 WHERE m.restaurante_id = :r AND m.numero > :n""")
            .param("r", s.restauranteId()).param("n", cantidad).query(Integer.class).list();
        if (!ocupadas.isEmpty())
            throw ApiException.conflicto("No se puede quitar la mesa " + ocupadas.get(0) + ": tiene una cuenta abierta");
        jdbc.sql("""
                INSERT INTO mesa (restaurante_id, numero)
                SELECT :r, g FROM generate_series(1, :n) g
                ON CONFLICT (restaurante_id, numero) DO NOTHING""")
            .param("r", s.restauranteId()).param("n", cantidad).update();
        jdbc.sql("UPDATE mesa SET activa = (numero <= :n) WHERE restaurante_id = :r")
            .param("r", s.restauranteId()).param("n", cantidad).update();
        bitacora.empleado(s, "MESAS_CAMBIADAS", Map.of("cantidad", cantidad));
        eventos.enviar(s.restauranteId(), "mesas", Map.of(), "salon", "caja");
    }

    // ------------------------------------------------------------ empleados
    public List<Map<String, Object>> empleados(Sesion s) {
        return jdbc.sql("""
                SELECT id, nombre, rol, correo, activo, creado_en AS "creadoEn"
                  FROM empleado WHERE restaurante_id = :r
                 ORDER BY activo DESC, CASE rol WHEN 'ADMIN' THEN 0 ELSE 1 END, nombre""")
            .param("r", s.restauranteId()).query().listOfRows();
    }

    @Transactional
    public UUID crearEmpleado(Sesion s, NuevoEmpleado d) {
        boolean admin = "ADMIN".equals(d.rol());
        if (admin && (d.correo() == null || d.clave() == null || d.pin() == null))
            throw ApiException.invalido("Un administrador necesita correo, clave y PIN");
        if (admin) correoLibre(d.correo(), null);
        UUID id = jdbc.sql("""
                INSERT INTO empleado (restaurante_id, nombre, rol, correo, clave_hash, pin_hash)
                VALUES (:r, :n, :rol, :c, :h, :p) RETURNING id""")
            .param("r", s.restauranteId()).param("n", d.nombre().trim()).param("rol", d.rol())
            .param("c", admin ? d.correo().toLowerCase() : null)
            .param("h", admin ? encoder.encode(d.clave()) : null)
            .param("p", admin ? encoder.encode(d.pin()) : null)
            .query(UUID.class).single();
        bitacora.empleado(s, "EMPLEADO_CREADO", Map.of("nombre", d.nombre(), "rol", d.rol()));
        eventos.enviar(s.restauranteId(), "empleados", Map.of(), "admin");
        return id;
    }

    @Transactional
    public void actualizarEmpleado(Sesion s, UUID id, CambioEmpleado d) {
        record Actual(String rol, boolean activo, String correo, String clave, String pin) {}
        Actual a = jdbc.sql("""
                SELECT rol, activo, correo, clave_hash, pin_hash FROM empleado
                 WHERE id = :id AND restaurante_id = :r FOR UPDATE""")
            .param("id", id).param("r", s.restauranteId())
            .query((rs, n) -> new Actual(rs.getString(1), rs.getBoolean(2), rs.getString(3),
                    rs.getString(4), rs.getString(5)))
            .optional().orElseThrow(() -> ApiException.noEncontrado("El empleado"));

        String rolFinal = d.rol() != null ? d.rol() : a.rol();
        boolean activoFinal = d.activo() != null ? d.activo() : a.activo();
        boolean dejaDeSerAdmin = "ADMIN".equals(a.rol()) && (!"ADMIN".equals(rolFinal) || !activoFinal);

        if (id.equals(s.empleadoId()) && dejaDeSerAdmin)
            throw ApiException.conflicto("No puede quitarse a usted mismo el cargo de administrador");
        if (dejaDeSerAdmin && adminsActivos(s) <= 1)
            throw ApiException.conflicto("Debe quedar al menos un administrador");

        if ("ADMIN".equals(rolFinal)) {
            boolean tieneCorreo = d.correo() != null || a.correo() != null;
            boolean tieneClave = d.clave() != null || a.clave() != null;
            boolean tienePin = d.pin() != null || a.pin() != null;
            if (!tieneCorreo || !tieneClave || !tienePin)
                throw ApiException.invalido("Para ser administrador necesita correo, clave y PIN");
            if (d.correo() != null) correoLibre(d.correo(), id);
        }

        jdbc.sql("""
                UPDATE empleado SET
                  nombre     = COALESCE(:n, nombre),
                  rol        = :rol,
                  activo     = :activo,
                  correo     = COALESCE(:c, correo),
                  clave_hash = COALESCE(:h, clave_hash),
                  pin_hash   = COALESCE(:p, pin_hash)
                WHERE id = :id AND restaurante_id = :r""")
            .param("n", d.nombre() == null ? null : d.nombre().trim())
            .param("rol", rolFinal).param("activo", activoFinal)
            .param("c", d.correo() == null ? null : d.correo().toLowerCase())
            .param("h", d.clave() == null ? null : encoder.encode(d.clave()))
            .param("p", d.pin() == null ? null : encoder.encode(d.pin()))
            .param("id", id).param("r", s.restauranteId())
            .update();

        Map<String, Object> det = new LinkedHashMap<>();
        det.put("empleado", id);
        if (d.rol() != null) det.put("rol", d.rol());
        if (d.activo() != null) det.put("activo", d.activo());
        if (d.pin() != null) det.put("pin", "cambiado");
        bitacora.empleado(s, "EMPLEADO_ACTUALIZADO", det);
        eventos.enviar(s.restauranteId(), "empleados", Map.of(), "admin");
    }

    private long adminsActivos(Sesion s) {
        return jdbc.sql("SELECT count(*) FROM empleado WHERE restaurante_id = :r AND rol = 'ADMIN' AND activo")
            .param("r", s.restauranteId()).query(Long.class).single();
    }

    private void correoLibre(String correo, UUID excepto) {
        long n = jdbc.sql("SELECT count(*) FROM empleado WHERE lower(correo) = lower(:c) AND id <> CAST(:e AS uuid)")
            .param("c", correo).param("e", excepto == null ? new UUID(0, 0) : excepto)
            .query(Long.class).single();
        if (n > 0) throw ApiException.conflicto("Ese correo ya está en uso");
    }

    // ------------------------------------------------------------ equipos
    /**
     * Código de 6 dígitos para vincular un equipo nuevo. Vence en pocos minutos.
     * Sin @Transactional a propósito: si un código choca, Postgres abortaría la
     * transacción completa y el reintento fallaría.
     */
    public Map<String, Object> codigoVinculacion(Sesion s, Integer minutos) {
        int vigencia = minutos == null ? 10 : Math.max(2, Math.min(minutos, 60));
        for (int intento = 0; intento < 5; intento++) {
            String codigo = Aleatorio.digitos(6);
            try {
                jdbc.sql("DELETE FROM codigo_vinculacion WHERE expira_en < now() - interval '1 day'").update();
                jdbc.sql("""
                        INSERT INTO codigo_vinculacion (codigo, restaurante_id, creado_por, expira_en)
                        VALUES (:c, :r, :e, now() + make_interval(mins => :m))""")
                    .param("c", codigo).param("r", s.restauranteId()).param("e", s.empleadoId())
                    .param("m", vigencia).update();
                return Map.of("codigo", codigo, "minutos", vigencia);
            } catch (DuplicateKeyException ignorado) {
                // otro restaurante tiene ese mismo código vigente: se intenta con otro
            }
        }
        throw ApiException.conflicto("No se pudo generar el código. Intente de nuevo.");
    }

    public List<Map<String, Object>> equipos(Sesion s) {
        return jdbc.sql("""
                SELECT q.id, q.nombre, q.activo, q.vinculado_en AS "vinculadoEn", q.ultimo_uso AS "ultimoUso",
                       e.nombre AS "vinculadoPor"
                  FROM equipo q JOIN empleado e ON e.id = q.vinculado_por
                 WHERE q.restaurante_id = :r
                 ORDER BY q.activo DESC, q.vinculado_en DESC""")
            .param("r", s.restauranteId()).query().listOfRows();
    }

    @Transactional
    public void desvincularEquipo(Sesion s, UUID id) {
        int n = jdbc.sql("UPDATE equipo SET activo = FALSE WHERE id = :id AND restaurante_id = :r")
            .param("id", id).param("r", s.restauranteId()).update();
        if (n == 0) throw ApiException.noEncontrado("El equipo");
        bitacora.empleado(s, "EQUIPO_DESVINCULADO", Map.of("equipo", id));
    }

    public List<Map<String, Object>> bitacora(Sesion s, int limite) {
        return jdbc.sql("""
                SELECT b.creado_en AS "creadoEn", b.accion, b.detalle::text AS detalle, e.nombre AS quien
                  FROM bitacora b LEFT JOIN empleado e ON e.id = b.actor_id
                 WHERE b.restaurante_id = :r
                 ORDER BY b.creado_en DESC LIMIT :l""")
            .param("r", s.restauranteId()).param("l", Math.min(limite, 500))
            .query().listOfRows();
    }
}
