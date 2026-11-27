package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.comun.LimiteIntentos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.operacion.OperacionDtos.*;

@Service
public class CajaService {

    private final JdbcClient jdbc;
    private final PedidoDatos datos;
    private final Eventos eventos;
    private final PasswordEncoder encoder;
    private final LimiteIntentos limite;

    public CajaService(JdbcClient jdbc, PedidoDatos datos, Eventos eventos,
                       PasswordEncoder encoder, LimiteIntentos limite) {
        this.jdbc = jdbc;
        this.datos = datos;
        this.eventos = eventos;
        this.encoder = encoder;
        this.limite = limite;
    }

    /** Cuentas abiertas (mesas y domicilios) con sus productos y la propina sugerida. */
    public List<Map<String, Object>> cuentas(Sesion s) {
        UUID r = s.restauranteId();
        BigDecimal pct = jdbc.sql("SELECT propina_pct FROM restaurante WHERE id = :r")
            .param("r", r).query(BigDecimal.class).single();

        List<Map<String, Object>> pedidos = jdbc.sql("""
                SELECT p.id, p.tipo, m.numero AS mesa, e.nombre AS mesero, p.abierto_en AS "abiertoEn",
                       p.cliente_nombre AS cliente, p.pago_previsto AS "pagoPrevisto",
                       p.estado_envio AS "estadoEnvio"
                  FROM pedido p
                  LEFT JOIN mesa m ON m.id = p.mesa_id
                  LEFT JOIN empleado e ON e.id = p.mesero_id
                 WHERE p.restaurante_id = :r AND p.estado = 'ABIERTO'
                 ORDER BY p.tipo DESC, m.numero, p.abierto_en""")
            .param("r", r).query().listOfRows();

        List<UUID> ids = pedidos.stream().map(p -> (UUID) p.get("id")).toList();
        Map<Object, List<Map<String, Object>>> items = new HashMap<>();
        for (Map<String, Object> it : datos.itemsDePedidos(r, ids, true))
            items.computeIfAbsent(it.get("pedidoId"), k -> new ArrayList<>()).add(it);

        List<Map<String, Object>> salida = new ArrayList<>();
        for (Map<String, Object> p : pedidos) {
            List<Map<String, Object>> lista = items.getOrDefault(p.get("id"), List.of());
            long subtotal = lista.stream()
                    .filter(i -> !Boolean.TRUE.equals(i.get("anulado")))
                    .mapToLong(i -> ((Number) i.get("valor")).longValue()).sum();
            Map<String, Object> f = new LinkedHashMap<>(p);
            f.put("items", lista);
            f.put("subtotal", subtotal);
            f.put("propinaSugerida", "MESA".equals(p.get("tipo")) ? propina(subtotal, pct) : 0L);
            salida.add(f);
        }
        return salida;
    }

    /** Cobra la cuenta y devuelve el recibo listo para imprimir. */
    @Transactional
    public Map<String, Object> cobrar(Sesion s, UUID pedidoId, Cobrar d) {
        UUID r = s.restauranteId();
        record Ped(String tipo, String estado, Integer mesa) {}
        Ped p = jdbc.sql("""
                SELECT p.tipo, p.estado, m.numero FROM pedido p LEFT JOIN mesa m ON m.id = p.mesa_id
                 WHERE p.id = :id AND p.restaurante_id = :r FOR UPDATE OF p""")
            .param("id", pedidoId).param("r", r)
            .query((rs, n) -> new Ped(rs.getString(1), rs.getString(2), (Integer) rs.getObject(3)))
            .optional().orElseThrow(() -> ApiException.noEncontrado("La cuenta"));
        if (!"ABIERTO".equals(p.estado())) throw ApiException.conflicto("Esta cuenta ya fue cobrada o cerrada");

        long subtotal = datos.subtotal(r, pedidoId);
        if (subtotal == 0) throw ApiException.conflicto("La cuenta no tiene productos");

        long propina;
        if (d.propina() != null) {
            propina = d.propina();
        } else if ("MESA".equals(p.tipo())) {
            BigDecimal pct = jdbc.sql("SELECT propina_pct FROM restaurante WHERE id = :r")
                .param("r", r).query(BigDecimal.class).single();
            propina = propina(subtotal, pct);
        } else {
            propina = 0;
        }
        long total = subtotal + propina;

        Long recibido = null;
        if ("EFECTIVO".equals(d.metodo()) && d.recibido() != null) {
            if (d.recibido() < total) throw ApiException.invalido("El efectivo recibido no alcanza para el total");
            recibido = d.recibido();
        }

        long numero = jdbc.sql("SELECT tomar_numero_recibo(:r)").param("r", r).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO pago (restaurante_id, pedido_id, numero_recibo, metodo, subtotal, propina,
                                  total, recibido, cobrado_por)
                VALUES (:r, :p, :n, :m, :s, :pr, :t, :rec, :c)""")
            .param("r", r).param("p", pedidoId).param("n", numero).param("m", d.metodo())
            .param("s", subtotal).param("pr", propina).param("t", total).param("rec", recibido)
            .param("c", s.empleadoId())
            .update();
        jdbc.sql("UPDATE pedido SET estado = 'COBRADO', cerrado_en = now() WHERE id = :p")
            .param("p", pedidoId).update();

        Map<String, Object> msg = new HashMap<>();
        msg.put("pedidoId", pedidoId);
        msg.put("recibo", numero);
        if (p.mesa() != null) msg.put("mesa", p.mesa());
        eventos.enviar(r, "pedido_cobrado", msg, "caja", "salon", "domicilios", "admin");
        return recibo(s, numero);
    }

    /** Recibo para imprimir en tirilla. NO es factura electrónica. */
    public Map<String, Object> recibo(Sesion s, long numero) {
        UUID r = s.restauranteId();
        Map<String, Object> rec = jdbc.sql("""
                SELECT g.numero_recibo AS numero, g.metodo, g.subtotal, g.propina, g.total, g.recibido,
                       g.cobrado_en AS "cobradoEn", caj.nombre AS cajero,
                       p.id AS "pedidoId", p.tipo, m.numero AS mesa, me.nombre AS mesero,
                       p.cliente_nombre AS cliente, p.direccion,
                       rs.nombre AS restaurante, rs.nit, rs.direccion AS "direccionRestaurante", rs.telefono
                  FROM pago g
                  JOIN pedido p ON p.id = g.pedido_id
                  JOIN empleado caj ON caj.id = g.cobrado_por
                  JOIN restaurante rs ON rs.id = g.restaurante_id
                  LEFT JOIN mesa m ON m.id = p.mesa_id
                  LEFT JOIN empleado me ON me.id = p.mesero_id
                 WHERE g.restaurante_id = :r AND g.numero_recibo = :n""")
            .param("r", r).param("n", numero).query().listOfRows()
            .stream().findFirst()
            .orElseThrow(() -> ApiException.noEncontrado("El recibo " + numero));
        return completarRecibo(r, rec);
    }

    private Map<String, Object> completarRecibo(UUID r, Map<String, Object> rec) {
        Map<String, Object> salida = new LinkedHashMap<>(rec);
        salida.put("items", jdbc.sql("""
                SELECT i.nombre_producto AS nombre, i.precio_unitario AS precio,
                       sum(i.cantidad) AS cantidad, sum(i.cantidad * i.precio_unitario) AS valor
                  FROM pedido_item i JOIN comanda c ON c.id = i.comanda_id
                 WHERE i.restaurante_id = :r AND c.pedido_id = :p AND NOT i.anulado
                 GROUP BY i.nombre_producto, i.precio_unitario
                 ORDER BY min(c.enviada_en), i.nombre_producto""")
            .param("r", r).param("p", rec.get("pedidoId")).query().listOfRows());
        Object recibido = rec.get("recibido");
        if (recibido != null)
            salida.put("cambio", ((Number) recibido).longValue() - ((Number) rec.get("total")).longValue());
        salida.put("nota", "Documento no válido como factura electrónica");
        return salida;
    }

    /**
     * Quitar un producto ya enviado. Pide el PIN de cualquier administrador
     * y deja registrado quién lo pidió, quién lo autorizó y por qué.
     */
    @Transactional
    public Map<String, Object> anular(Sesion s, UUID itemId, Anular d) {
        UUID r = s.restauranteId();
        String llave = "anular:" + r;
        limite.verificar(llave);

        record Item(long valor, String nombre, boolean anulado, UUID pedidoId, String estadoPedido) {}
        Item it = jdbc.sql("""
                SELECT i.cantidad * i.precio_unitario, i.nombre_producto, i.anulado, c.pedido_id, p.estado
                  FROM pedido_item i
                  JOIN comanda c ON c.id = i.comanda_id
                  JOIN pedido p ON p.id = c.pedido_id
                 WHERE i.id = :id AND i.restaurante_id = :r
                 FOR UPDATE OF i""")
            .param("id", itemId).param("r", r)
            .query((rs, n) -> new Item(rs.getLong(1), rs.getString(2), rs.getBoolean(3),
                    rs.getObject(4, UUID.class), rs.getString(5)))
            .optional().orElseThrow(() -> ApiException.noEncontrado("El producto"));
        if (it.anulado()) throw ApiException.conflicto("Ese producto ya estaba anulado");
        if (!"ABIERTO".equals(it.estadoPedido())) throw ApiException.conflicto("Solo se anula en cuentas abiertas");

        record Admin(UUID id, String nombre, String pin) {}
        List<Admin> admins = jdbc.sql("""
                SELECT id, nombre, pin_hash FROM empleado
                 WHERE restaurante_id = :r AND rol = 'ADMIN' AND activo AND pin_hash IS NOT NULL""")
            .param("r", r)
            .query((rs, n) -> new Admin(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
            .list();
        Admin autoriza = admins.stream().filter(a -> encoder.matches(d.pin(), a.pin())).findFirst().orElse(null);
        if (autoriza == null) {
            limite.fallo(llave);
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Ese PIN no es de un administrador");
        }
        limite.exito(llave);

        jdbc.sql("UPDATE pedido_item SET anulado = TRUE WHERE id = :id").param("id", itemId).update();
        jdbc.sql("""
                INSERT INTO anulacion (restaurante_id, pedido_item_id, motivo, valor, solicitado_por, autorizado_por)
                VALUES (:r, :i, :m, :v, :s, :a)""")
            .param("r", r).param("i", itemId).param("m", d.motivo().trim()).param("v", it.valor())
            .param("s", s.empleadoId()).param("a", autoriza.id())
            .update();

        // Si la cuenta quedó vacía, se cierra y la mesa queda libre
        if (datos.subtotal(r, it.pedidoId()) == 0) {
            jdbc.sql("UPDATE pedido SET estado = 'CANCELADO', cerrado_en = now() WHERE id = :p")
                .param("p", it.pedidoId()).update();
        }
        eventos.enviar(r, "item_anulado", Map.of("pedidoId", it.pedidoId(), "producto", it.nombre()),
                "cocina", "salon", "caja", "domicilios", "admin");
        return Map.of("anulado", it.nombre(), "autorizo", autoriza.nombre(), "valor", it.valor());
    }

    private static long propina(long subtotal, BigDecimal pct) {
        // Se redondea a la centena, como se cobra en Colombia
        BigDecimal p = BigDecimal.valueOf(subtotal).multiply(pct).divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP);
        return p.divide(BigDecimal.valueOf(100), 0, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).longValue();
    }
}
