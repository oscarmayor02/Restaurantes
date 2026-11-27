package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class CocinaService {

    private final JdbcClient jdbc;
    private final PedidoDatos datos;
    private final Eventos eventos;

    public CocinaService(JdbcClient jdbc, PedidoDatos datos, Eventos eventos) {
        this.jdbc = jdbc;
        this.datos = datos;
        this.eventos = eventos;
    }

    /** Comandas por preparar, de la más vieja a la más nueva, mesas y domicilios juntos. */
    public List<Map<String, Object>> pendientes(Sesion s) {
        UUID r = s.restauranteId();
        List<Map<String, Object>> comandas = jdbc.sql("""
                SELECT c.id, c.enviada_en AS "enviadaEn", p.tipo, p.id AS "pedidoId",
                       m.numero AS mesa, e.nombre AS mesero, p.cliente_nombre AS cliente
                  FROM comanda c
                  JOIN pedido p ON p.id = c.pedido_id
                  LEFT JOIN mesa m ON m.id = p.mesa_id
                  LEFT JOIN empleado e ON e.id = p.mesero_id
                 WHERE c.restaurante_id = :r AND c.estado = 'EN_COCINA' AND p.estado <> 'CANCELADO'
                 ORDER BY c.enviada_en""")
            .param("r", r).query().listOfRows();

        List<UUID> ids = comandas.stream().map(c -> (UUID) c.get("id")).toList();
        Map<Object, List<Map<String, Object>>> porComanda = new HashMap<>();
        for (Map<String, Object> it : datos.itemsDeComandas(r, ids))
            porComanda.computeIfAbsent(it.get("comandaId"), k -> new ArrayList<>()).add(it);

        List<Map<String, Object>> salida = new ArrayList<>();
        for (Map<String, Object> c : comandas) {
            List<Map<String, Object>> items = porComanda.getOrDefault(c.get("id"), List.of());
            if (items.isEmpty()) continue;  // todo se anuló: no hay nada que cocinar
            Map<String, Object> fila = new LinkedHashMap<>(c);
            fila.put("items", items);
            salida.add(fila);
        }
        return salida;
    }

    /** "Pedido listo": avisa al mesero de esa mesa, o a caja si es domicilio. */
    @Transactional
    public void lista(Sesion s, UUID comandaId) {
        UUID r = s.restauranteId();
        UUID pedidoId = jdbc.sql("""
                UPDATE comanda SET estado = 'LISTA', lista_en = now()
                 WHERE id = :id AND restaurante_id = :r AND estado = 'EN_COCINA'
                RETURNING pedido_id""")
            .param("id", comandaId).param("r", r).query(UUID.class).optional()
            .orElseThrow(() -> ApiException.conflicto("Esa comanda ya no está en preparación"));

        Map<String, Object> p = jdbc.sql("""
                SELECT p.tipo, m.numero AS mesa, p.mesero_id AS "meseroId", p.cliente_nombre AS cliente
                  FROM pedido p LEFT JOIN mesa m ON m.id = p.mesa_id WHERE p.id = :p""")
            .param("p", pedidoId).query().singleRow();

        Map<String, Object> msg = new HashMap<>();
        msg.put("comandaId", comandaId);
        msg.put("pedidoId", pedidoId);
        if (p.get("mesa") != null) msg.put("mesa", p.get("mesa"));
        if (p.get("cliente") != null) msg.put("cliente", p.get("cliente"));

        eventos.enviar(r, "comanda_lista", msg, "cocina", "salon");
        if ("MESA".equals(p.get("tipo")) && p.get("meseroId") != null) {
            eventos.enviar(r, "aviso", msg, "mesero/" + p.get("meseroId"));
        } else if ("DOMICILIO".equals(p.get("tipo"))) {
            eventos.enviar(r, "domicilio_listo", msg, "domicilios", "caja");
        }
    }

    /** Por si cocina tocó "listo" en la comanda equivocada. Solo en los 3 minutos siguientes. */
    @Transactional
    public void deshacer(Sesion s, UUID comandaId) {
        int n = jdbc.sql("""
                UPDATE comanda SET estado = 'EN_COCINA', lista_en = NULL
                 WHERE id = :id AND restaurante_id = :r AND estado = 'LISTA'
                   AND lista_en > now() - interval '3 minutes'""")
            .param("id", comandaId).param("r", s.restauranteId()).update();
        if (n == 0) throw ApiException.conflicto("Ya no se puede deshacer");
        eventos.enviar(s.restauranteId(), "comanda_devuelta", Map.of("comandaId", comandaId),
                "cocina", "salon", "domicilios");
    }
}
