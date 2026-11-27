package com.syrasas.pedidos.plataforma;

import com.syrasas.pedidos.comun.Aleatorio;
import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Bitacora;
import com.syrasas.pedidos.comun.LimiteIntentos;
import com.syrasas.pedidos.seguridad.TokenService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.plataforma.PlataformaDtos.*;

@Service
public class PlataformaService {

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final LimiteIntentos limite;
    private final Bitacora bitacora;

    public PlataformaService(JdbcClient jdbc, PasswordEncoder encoder, TokenService tokens,
                             LimiteIntentos limite, Bitacora bitacora) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.tokens = tokens;
        this.limite = limite;
        this.bitacora = bitacora;
    }

    // ------------------------------------------------------------ entrada
    public Map<String, Object> login(Login d) {
        String llave = "plataforma:" + d.correo().toLowerCase();
        limite.verificar(llave);
        record Fila(UUID id, String nombre, String hash) {}
        Fila f = jdbc.sql("SELECT id, nombre, clave_hash FROM plataforma_admin WHERE correo = lower(:c) AND activo")
                .param("c", d.correo())
                .query((rs, n) -> new Fila(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
                .optional().orElse(null);
        if (f == null || !encoder.matches(d.clave(), f.hash())) {
            limite.fallo(llave);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Correo o clave incorrectos");
        }
        limite.exito(llave);
        return Map.of("token", tokens.plataforma(f.id(), f.nombre()), "nombre", f.nombre());
    }

    // ------------------------------------------------------------ restaurantes
    public List<Map<String, Object>> restaurantes() {
        return jdbc.sql("""
                SELECT r.id, r.nombre, r.codigo, r.estado, r.mensualidad, r.dia_cobro AS "diaCobro",
                       p.nombre AS plan, r.creado_en AS "creadoEn",
                       (SELECT COALESCE(sum(c.valor), 0) FROM cobro_plataforma c
                         WHERE c.restaurante_id = r.id AND c.estado = 'PENDIENTE') AS "saldoPendiente",
                       (SELECT count(*) FROM equipo q WHERE q.restaurante_id = r.id AND q.activo) AS equipos,
                       (SELECT max(g.cobrado_en) FROM pago g WHERE g.restaurante_id = r.id) AS "ultimaVenta",
                       (SELECT e.correo FROM empleado e WHERE e.restaurante_id = r.id AND e.rol = 'ADMIN'
                         AND e.activo ORDER BY e.creado_en LIMIT 1) AS "correoAdmin"
                  FROM restaurante r
                  LEFT JOIN plan p ON p.id = r.plan_id
                 ORDER BY r.creado_en DESC""")
            .query().listOfRows();
    }

    /**
     * Da de alta un restaurante nuevo con sus mesas y su administrador.
     * Devuelve la clave y el PIN temporales UNA sola vez: hay que entregárselos al dueño.
     */
    @Transactional
    public Map<String, Object> crearRestaurante(NuevoRestaurante d, UUID actor) {
        String codigo = d.codigo().toLowerCase();
        if (jdbc.sql("SELECT count(*) FROM restaurante WHERE codigo = :c").param("c", codigo)
                .query(Long.class).single() > 0)
            throw ApiException.conflicto("Ya existe un restaurante con el código " + codigo);
        if (jdbc.sql("SELECT count(*) FROM empleado WHERE lower(correo) = lower(:c)").param("c", d.adminCorreo())
                .query(Long.class).single() > 0)
            throw ApiException.conflicto("Ese correo ya es administrador de otro restaurante");

        UUID rid = jdbc.sql("""
                INSERT INTO restaurante (nombre, codigo, estado, plan_id, mensualidad, dia_cobro, creado_por)
                VALUES (:n, :c, :e, CAST(:p AS uuid), :m, :d, :a) RETURNING id""")
            .param("n", d.nombre()).param("c", codigo)
            .param("e", d.estado() == null ? "PRUEBA" : d.estado())
            .param("p", d.planId()).param("m", d.mensualidad())
            .param("d", d.diaCobro() == null ? 1 : d.diaCobro()).param("a", actor)
            .query(UUID.class).single();

        jdbc.sql("INSERT INTO mesa (restaurante_id, numero) SELECT :r, g FROM generate_series(1, :n) g")
            .param("r", rid).param("n", d.mesas() == null ? 10 : d.mesas()).update();

        String clave = Aleatorio.clave(10);
        String pin = Aleatorio.digitos(4);
        jdbc.sql("""
                INSERT INTO empleado (restaurante_id, nombre, rol, correo, clave_hash, pin_hash, debe_cambiar_clave)
                VALUES (:r, :n, 'ADMIN', lower(:c), :h, :p, TRUE)""")
            .param("r", rid).param("n", d.adminNombre()).param("c", d.adminCorreo())
            .param("h", encoder.encode(clave)).param("p", encoder.encode(pin))
            .update();

        bitacora.registrar(rid, "PLATAFORMA", actor, "RESTAURANTE_CREADO", Map.of("codigo", codigo));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", rid);
        r.put("codigo", codigo);
        r.put("adminCorreo", d.adminCorreo().toLowerCase());
        r.put("claveTemporal", clave);
        r.put("pinTemporal", pin);
        r.put("aviso", "Entregue la clave y el PIN al administrador. No se volverán a mostrar.");
        return r;
    }

    @Transactional
    public void actualizarRestaurante(UUID id, CambioRestaurante d, UUID actor) {
        int n = jdbc.sql("""
                UPDATE restaurante SET
                  nombre      = COALESCE(:nombre, nombre),
                  estado      = COALESCE(:estado, estado),
                  mensualidad = COALESCE(:mensualidad, mensualidad),
                  dia_cobro   = COALESCE(:dia, dia_cobro),
                  plan_id     = COALESCE(CAST(:plan AS uuid), plan_id)
                WHERE id = :id""")
            .param("nombre", d.nombre()).param("estado", d.estado())
            .param("mensualidad", d.mensualidad()).param("dia", d.diaCobro())
            .param("plan", d.planId()).param("id", id)
            .update();
        if (n == 0) throw ApiException.noEncontrado("El restaurante");
        Map<String, Object> det = new LinkedHashMap<>();
        if (d.estado() != null) det.put("estado", d.estado());
        if (d.mensualidad() != null) det.put("mensualidad", d.mensualidad());
        bitacora.registrar(id, "PLATAFORMA", actor, "RESTAURANTE_ACTUALIZADO", det);
    }

    /** Cuando el dueño de un restaurante olvida su clave. */
    @Transactional
    public Map<String, Object> restablecerAdmin(UUID restauranteId, UUID actor) {
        UUID admin = jdbc.sql("""
                SELECT id FROM empleado WHERE restaurante_id = :r AND rol = 'ADMIN' AND activo
                 ORDER BY creado_en LIMIT 1""")
            .param("r", restauranteId).query(UUID.class).optional()
            .orElseThrow(() -> ApiException.noEncontrado("El administrador"));
        String clave = Aleatorio.clave(10);
        String pin = Aleatorio.digitos(4);
        jdbc.sql("UPDATE empleado SET clave_hash = :h, pin_hash = :p, debe_cambiar_clave = TRUE WHERE id = :id")
            .param("h", encoder.encode(clave)).param("p", encoder.encode(pin)).param("id", admin).update();
        bitacora.registrar(restauranteId, "PLATAFORMA", actor, "ADMIN_RESTABLECIDO", Map.of());
        return Map.of("claveTemporal", clave, "pinTemporal", pin);
    }

    // ------------------------------------------------------------ planes
    public List<Map<String, Object>> planes() {
        return jdbc.sql("""
                SELECT id, nombre, mensualidad, max_equipos AS "maxEquipos", activo
                  FROM plan ORDER BY mensualidad""").query().listOfRows();
    }

    public UUID crearPlan(NuevoPlan d) {
        return jdbc.sql("INSERT INTO plan (nombre, mensualidad, max_equipos) VALUES (:n, :m, :x) RETURNING id")
            .param("n", d.nombre()).param("m", d.mensualidad()).param("x", d.maxEquipos())
            .query(UUID.class).single();
    }

    // ------------------------------------------------------------ cobros
    public List<Map<String, Object>> cobros(String estado) {
        return jdbc.sql("""
                SELECT c.id, c.restaurante_id AS "restauranteId", r.nombre AS restaurante,
                       c.periodo, c.concepto, c.valor, c.estado, c.pagado_en AS "pagadoEn", c.nota
                  FROM cobro_plataforma c JOIN restaurante r ON r.id = c.restaurante_id
                 WHERE (CAST(:e AS text) IS NULL OR c.estado = :e)
                 ORDER BY c.periodo DESC, r.nombre""")
            .param("e", estado).query().listOfRows();
    }

    /** Crea la mensualidad del mes para cada restaurante activo. Se puede correr varias veces. */
    @Transactional
    public int generarMensualidades(YearMonth periodo) {
        return jdbc.sql("""
                INSERT INTO cobro_plataforma (restaurante_id, periodo, concepto, valor)
                SELECT id, :p, 'MENSUALIDAD', mensualidad FROM restaurante
                 WHERE estado = 'ACTIVO' AND mensualidad > 0
                ON CONFLICT (restaurante_id, periodo, concepto) DO NOTHING""")
            .param("p", periodo.atDay(1)).update();
    }

    public UUID crearCobro(NuevoCobro d) {
        LocalDate periodo = d.periodo() == null ? YearMonth.now().atDay(1) : d.periodo().atDay(1);
        return jdbc.sql("""
                INSERT INTO cobro_plataforma (restaurante_id, periodo, concepto, valor, nota)
                VALUES (:r, :p, :c, :v, :n) RETURNING id""")
            .param("r", d.restauranteId()).param("p", periodo).param("c", d.concepto())
            .param("v", d.valor()).param("n", d.nota())
            .query(UUID.class).single();
    }

    public void marcarPagado(UUID cobroId) {
        int n = jdbc.sql("UPDATE cobro_plataforma SET estado = 'PAGADO', pagado_en = now() WHERE id = :id AND estado = 'PENDIENTE'")
            .param("id", cobroId).update();
        if (n == 0) throw ApiException.conflicto("El cobro no existe o ya estaba pagado");
    }
}
