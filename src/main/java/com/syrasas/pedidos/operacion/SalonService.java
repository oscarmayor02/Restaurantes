package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Bitacora;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.syrasas.pedidos.operacion.OperacionDtos.*;

@Service
public class SalonService {

    private final JdbcClient jdbc;
    private final PedidoDatos datos;
    private final Eventos eventos;
    private final Bitacora bitacora;

    public SalonService(JdbcClient jdbc, PedidoDatos datos, Eventos eventos, Bitacora bitacora) {
        this.jdbc = jdbc;
        this.datos = datos;
        this.eventos = eventos;
        this.bitacora = bitacora;
    }

    /** Estado de cada mesa: LIBRE, EN_COCINA, LISTA (para llevar) o SERVIDA. */
    public List<Map<String, Object>> salon(Sesion s) {
        return jdbc.sql("""
                SELECT m.numero, p.id AS "pedidoId", p.abierto_en AS "abiertoEn",
                       e.id AS "meseroId", e.nombre AS mesero,
                       CASE WHEN p.id IS NULL THEN 'LIBRE'
                            WHEN EXISTS (SELECT 1 FROM comanda c WHERE c.pedido_id = p.id AND c.estado = 'EN_COCINA') THEN 'EN_COCINA'
                            WHEN EXISTS (SELECT 1 FROM comanda c WHERE c.pedido_id = p.id AND c.estado = 'LISTA') THEN 'LISTA'
                            ELSE 'SERVIDA' END AS estado,
                       COALESCE((SELECT sum(i.precio_unitario * i.cantidad)
                                   FROM pedido_item i JOIN comanda c ON c.id = i.comanda_id
                                  WHERE c.pedido_id = p.id AND NOT i.anulado), 0) AS total
                  FROM mesa m
                  LEFT JOIN pedido p ON p.restaurante_id = m.restaurante_id AND p.mesa_id = m.id AND p.estado = 'ABIERTO'
                  LEFT JOIN empleado e ON e.id = p.mesero_id
                 WHERE m.restaurante_id = :r AND m.activa
                 ORDER BY m.numero""")
            .param("r", s.restauranteId()).query().listOfRows();
    }

    /** Lo que lleva una mesa: para la hoja del mesero ("Ya lleva $89.800"). */
    public Map<String, Object> mesa(Sesion s, int numero) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("numero", numero);
        Optional<UUID> pedido = pedidoAbierto(s.restauranteId(), mesaId(s.restauranteId(), numero, false));
        r.put("pedidoId", pedido.orElse(null));
        r.put("items", pedido.map(p -> datos.itemsDePedidos(s.restauranteId(), List.of(p), false)).orElse(List.of()));
        r.put("total", pedido.map(p -> datos.subtotal(s.restauranteId(), p)).orElse(0L));
        return r;
    }

    @Transactional
    public Map<String, Object> enviarComanda(Sesion s, int numero, EnviarComanda d) {
        UUID r = s.restauranteId();
        UUID mesaId = mesaId(r, numero, true);
        UUID mesero = "MESERO".equals(s.rol()) || d.meseroId() == null ? s.empleadoId() : d.meseroId();

        UUID pedidoId = pedidoAbierto(r, mesaId).orElseGet(() -> jdbc.sql("""
                INSERT INTO pedido (restaurante_id, tipo, mesa_id, mesero_id, creado_por)
                VALUES (:r, 'MESA', :m, :me, :c) RETURNING id""")
            .param("r", r).param("m", mesaId).param("me", mesero).param("c", s.empleadoId())
            .query(UUID.class).single());

        UUID comandaId = datos.nuevaComanda(r, pedidoId, s.empleadoId(), d.items());
        eventos.enviar(r, "comanda_nueva", Map.of("mesa", numero, "comandaId", comandaId),
                "cocina", "salon", "caja");
        return Map.of("pedidoId", pedidoId, "comandaId", comandaId);
    }

    /**
     * Pasa la cuenta de una mesa a otra. Si la de destino está libre, se mueve;
     * si está ocupada, las dos cuentas se juntan en la de destino.
     */
    @Transactional
    public Map<String, Object> mover(Sesion s, int origen, int destino) {
        if (origen == destino) throw ApiException.invalido("Elija una mesa distinta");
        UUID r = s.restauranteId();
        // Se bloquean las dos mesas siempre en el mismo orden para evitar bloqueos cruzados
        List<Map<String, Object>> mesas = jdbc.sql("""
                SELECT id, numero FROM mesa
                 WHERE restaurante_id = :r AND numero IN (:a, :b) AND activa
                 ORDER BY numero FOR UPDATE""")
            .param("r", r).param("a", origen).param("b", destino).query().listOfRows();
        if (mesas.size() != 2) throw ApiException.noEncontrado("Una de las mesas");
        UUID mOrigen = null, mDestino = null;
        for (Map<String, Object> m : mesas) {
            if (((Number) m.get("numero")).intValue() == origen) mOrigen = (UUID) m.get("id");
            else mDestino = (UUID) m.get("id");
        }

        UUID pOrigen = pedidoAbierto(r, mOrigen)
                .orElseThrow(() -> ApiException.conflicto("La mesa " + origen + " no tiene cuenta abierta"));
        Optional<UUID> pDestino = pedidoAbierto(r, mDestino);

        String resultado;
        if (pDestino.isEmpty()) {
            jdbc.sql("UPDATE pedido SET mesa_id = :m WHERE id = :p AND restaurante_id = :r")
                .param("m", mDestino).param("p", pOrigen).param("r", r).update();
            resultado = "MOVIDA";
        } else {
            jdbc.sql("UPDATE comanda SET pedido_id = :d WHERE pedido_id = :o AND restaurante_id = :r")
                .param("d", pDestino.get()).param("o", pOrigen).param("r", r).update();
            jdbc.sql("UPDATE pedido SET estado = 'CANCELADO', cerrado_en = now() WHERE id = :o AND restaurante_id = :r")
                .param("o", pOrigen).param("r", r).update();
            resultado = "JUNTADA";
        }
        bitacora.empleado(s, "MESA_" + resultado, Map.of("origen", origen, "destino", destino));
        eventos.enviar(r, "mesa_movida", Map.of("origen", origen, "destino", destino, "resultado", resultado),
                "salon", "cocina", "caja");
        return Map.of("resultado", resultado, "mesa", destino);
    }

    /** Mesas listas para llevar. El mesero ve las suyas; el admin, todas. */
    public List<Map<String, Object>> avisos(Sesion s) {
        return jdbc.sql("""
                SELECT c.id AS "comandaId", m.numero AS mesa, c.lista_en AS "listaEn",
                       p.mesero_id AS "meseroId", e.nombre AS mesero
                  FROM comanda c
                  JOIN pedido p ON p.id = c.pedido_id
                  JOIN mesa m ON m.id = p.mesa_id
                  LEFT JOIN empleado e ON e.id = p.mesero_id
                 WHERE c.restaurante_id = :r AND c.estado = 'LISTA'
                   AND p.estado = 'ABIERTO' AND p.tipo = 'MESA'
                   AND (:todos OR p.mesero_id = :e)
                 ORDER BY c.lista_en""")
            .param("r", s.restauranteId()).param("todos", s.esAdmin()).param("e", s.empleadoId())
            .query().listOfRows();
    }

    /** "Ya la llevé". */
    @Transactional
    public void entregada(Sesion s, UUID comandaId) {
        int n = jdbc.sql("""
                UPDATE comanda SET estado = 'ENTREGADA', entregada_en = now()
                 WHERE id = :id AND restaurante_id = :r AND estado = 'LISTA'""")
            .param("id", comandaId).param("r", s.restauranteId()).update();
        if (n == 0) throw ApiException.conflicto("Esa comanda no estaba lista para llevar");
        eventos.enviar(s.restauranteId(), "comanda_entregada", Map.of("comandaId", comandaId), "salon");
    }

    // ------------------------------------------------------------ apoyo
    private UUID mesaId(UUID r, int numero, boolean bloquear) {
        return jdbc.sql("SELECT id FROM mesa WHERE restaurante_id = :r AND numero = :n AND activa"
                        + (bloquear ? " FOR UPDATE" : ""))
            .param("r", r).param("n", numero).query(UUID.class).optional()
            .orElseThrow(() -> ApiException.noEncontrado("La mesa " + numero));
    }

    private Optional<UUID> pedidoAbierto(UUID r, UUID mesaId) {
        return jdbc.sql("SELECT id FROM pedido WHERE restaurante_id = :r AND mesa_id = :m AND estado = 'ABIERTO'")
            .param("r", r).param("m", mesaId).query(UUID.class).optional();
    }
}
