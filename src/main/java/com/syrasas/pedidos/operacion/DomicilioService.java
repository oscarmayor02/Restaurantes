package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.operacion.OperacionDtos.*;

@Service
public class DomicilioService {

    private final JdbcClient jdbc;
    private final PedidoDatos datos;
    private final Eventos eventos;

    public DomicilioService(JdbcClient jdbc, PedidoDatos datos, Eventos eventos) {
        this.jdbc = jdbc;
        this.datos = datos;
        this.eventos = eventos;
    }

    /** El pedido que llegó por WhatsApp: se ingresa y va directo a cocina. */
    @Transactional
    public Map<String, Object> crear(Sesion s, NuevoDomicilio d) {
        UUID r = s.restauranteId();
        UUID pedidoId = jdbc.sql("""
                INSERT INTO pedido (restaurante_id, tipo, cliente_nombre, cliente_telefono, direccion,
                                    pago_previsto, estado_envio, creado_por)
                VALUES (:r, 'DOMICILIO', :c, :t, :d, :p, 'EN_COCINA', :e) RETURNING id""")
            .param("r", r).param("c", d.cliente().trim()).param("t", d.telefono())
            .param("d", d.direccion().trim()).param("p", d.pagoPrevisto()).param("e", s.empleadoId())
            .query(UUID.class).single();
        UUID comandaId = datos.nuevaComanda(r, pedidoId, s.empleadoId(), d.items());
        eventos.enviar(r, "domicilio_nuevo", Map.of("pedidoId", pedidoId, "cliente", d.cliente()),
                "cocina", "domicilios", "caja");
        return Map.of("pedidoId", pedidoId, "comandaId", comandaId);
    }

    /** Agregar algo que el cliente pidió después, mientras no haya salido. */
    @Transactional
    public Map<String, Object> agregar(Sesion s, UUID pedidoId, AgregarItems d) {
        UUID r = s.restauranteId();
        String envio = jdbc.sql("""
                SELECT estado_envio FROM pedido
                 WHERE id = :p AND restaurante_id = :r AND tipo = 'DOMICILIO' AND estado = 'ABIERTO'
                 FOR UPDATE""")
            .param("p", pedidoId).param("r", r).query(String.class).optional()
            .orElseThrow(() -> ApiException.noEncontrado("El domicilio abierto"));
        if (!"EN_COCINA".equals(envio)) throw ApiException.conflicto("El domicilio ya salió");
        UUID comandaId = datos.nuevaComanda(r, pedidoId, s.empleadoId(), d.items());
        eventos.enviar(r, "domicilio_actualizado", Map.of("pedidoId", pedidoId), "cocina", "domicilios", "caja");
        return Map.of("comandaId", comandaId);
    }

    /** Domicilios de hoy más cualquiera que siga pendiente de días anteriores. */
    public List<Map<String, Object>> listar(Sesion s) {
        UUID r = s.restauranteId();
        String zona = jdbc.sql("SELECT zona_horaria FROM restaurante WHERE id = :r")
            .param("r", r).query(String.class).single();
        OffsetDateTime desde = LocalDate.now(ZoneId.of(zona)).atStartOfDay(ZoneId.of(zona)).toOffsetDateTime();

        List<Map<String, Object>> doms = jdbc.sql("""
                SELECT p.id, p.cliente_nombre AS cliente, p.cliente_telefono AS telefono, p.direccion,
                       p.pago_previsto AS "pagoPrevisto", p.estado, p.estado_envio AS "estadoEnvio",
                       p.abierto_en AS "abiertoEn", d.nombre AS domiciliario,
                       EXISTS (SELECT 1 FROM comanda c WHERE c.pedido_id = p.id AND c.estado = 'EN_COCINA') AS "enCocina",
                       COALESCE((SELECT sum(i.precio_unitario * i.cantidad)
                                   FROM pedido_item i JOIN comanda c ON c.id = i.comanda_id
                                  WHERE c.pedido_id = p.id AND NOT i.anulado), 0) AS total
                  FROM pedido p LEFT JOIN empleado d ON d.id = p.domiciliario_id
                 WHERE p.restaurante_id = :r AND p.tipo = 'DOMICILIO' AND p.estado <> 'CANCELADO'
                   AND (p.abierto_en >= :desde OR p.estado = 'ABIERTO' OR p.estado_envio <> 'ENTREGADO')
                 ORDER BY p.abierto_en DESC""")
            .param("r", r).param("desde", desde).query().listOfRows();

        List<UUID> ids = doms.stream().map(x -> (UUID) x.get("id")).toList();
        Map<Object, List<Map<String, Object>>> items = new HashMap<>();
        for (Map<String, Object> it : datos.itemsDePedidos(r, ids, false))
            items.computeIfAbsent(it.get("pedidoId"), k -> new ArrayList<>()).add(it);

        List<Map<String, Object>> salida = new ArrayList<>();
        for (Map<String, Object> d : doms) {
            Map<String, Object> f = new LinkedHashMap<>(d);
            f.put("items", items.getOrDefault(d.get("id"), List.of()));
            salida.add(f);
        }
        return salida;
    }

    @Transactional
    public void cambiarEstado(Sesion s, UUID pedidoId, EstadoDomicilio d) {
        UUID r = s.restauranteId();
        String actual = jdbc.sql("""
                SELECT estado_envio FROM pedido
                 WHERE id = :p AND restaurante_id = :r AND tipo = 'DOMICILIO' AND estado <> 'CANCELADO'
                 FOR UPDATE""")
            .param("p", pedidoId).param("r", r).query(String.class).optional()
            .orElseThrow(() -> ApiException.noEncontrado("El domicilio"));

        if ("EN_CAMINO".equals(d.estado())) {
            if (!"EN_COCINA".equals(actual)) throw ApiException.conflicto("Ese domicilio ya había salido");
            long enCocina = jdbc.sql("SELECT count(*) FROM comanda WHERE pedido_id = :p AND estado = 'EN_COCINA'")
                .param("p", pedidoId).query(Long.class).single();
            if (enCocina > 0) throw ApiException.conflicto("Cocina todavía no lo tiene listo");
            UUID domiciliario = "DOMICILIARIO".equals(s.rol()) ? s.empleadoId() : d.domiciliarioId();
            jdbc.sql("""
                    UPDATE pedido SET estado_envio = 'EN_CAMINO',
                           domiciliario_id = COALESCE(CAST(:d AS uuid), domiciliario_id)
                     WHERE id = :p AND restaurante_id = :r""")
                .param("d", domiciliario).param("p", pedidoId).param("r", r).update();
            jdbc.sql("UPDATE comanda SET estado = 'ENTREGADA', entregada_en = now() WHERE pedido_id = :p AND estado = 'LISTA'")
                .param("p", pedidoId).update();
        } else {
            if (!"EN_CAMINO".equals(actual)) throw ApiException.conflicto("Primero marque que el domicilio salió");
            jdbc.sql("UPDATE pedido SET estado_envio = 'ENTREGADO' WHERE id = :p AND restaurante_id = :r")
                .param("p", pedidoId).param("r", r).update();
        }
        eventos.enviar(r, "domicilio_estado", Map.of("pedidoId", pedidoId, "estado", d.estado()),
                "domicilios", "caja");
    }
}
