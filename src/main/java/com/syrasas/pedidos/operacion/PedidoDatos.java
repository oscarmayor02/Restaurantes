package com.syrasas.pedidos.operacion;

import com.syrasas.pedidos.comun.ApiException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.syrasas.pedidos.operacion.OperacionDtos.ItemNuevo;

/** Piezas compartidas por salón, domicilios y caja. */
@Component
public class PedidoDatos {

    private final JdbcClient jdbc;

    public PedidoDatos(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Crea una ronda para cocina. El nombre y el precio se copian desde la carta en este momento. */
    public UUID nuevaComanda(UUID r, UUID pedidoId, UUID enviadaPor, List<ItemNuevo> items) {
        UUID comandaId = jdbc.sql("""
                INSERT INTO comanda (restaurante_id, pedido_id, enviada_por)
                VALUES (:r, :p, :e) RETURNING id""")
            .param("r", r).param("p", pedidoId).param("e", enviadaPor)
            .query(UUID.class).single();

        for (ItemNuevo it : items) {
            record Producto(String nombre, long precio) {}
            Producto p = jdbc.sql("SELECT nombre, precio FROM producto WHERE id = :id AND restaurante_id = :r AND activo")
                .param("id", it.productoId()).param("r", r)
                .query((rs, n) -> new Producto(rs.getString(1), rs.getLong(2)))
                .optional()
                .orElseThrow(() -> ApiException.invalido("Un producto del pedido ya no está en la carta. Actualice y vuelva a intentar."));
            String nota = it.nota() == null || it.nota().isBlank() ? null : it.nota().trim();
            jdbc.sql("""
                    INSERT INTO pedido_item (restaurante_id, comanda_id, producto_id, nombre_producto,
                                             precio_unitario, cantidad, nota)
                    VALUES (:r, :c, :p, :n, :precio, :cant, :nota)""")
                .param("r", r).param("c", comandaId).param("p", it.productoId())
                .param("n", p.nombre()).param("precio", p.precio())
                .param("cant", it.cantidad()).param("nota", nota)
                .update();
        }
        return comandaId;
    }

    /** Productos de varios pedidos, con el id del pedido para agruparlos. */
    public List<Map<String, Object>> itemsDePedidos(UUID r, List<UUID> pedidos, boolean conAnulados) {
        if (pedidos.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT i.id, c.pedido_id AS "pedidoId", c.id AS "comandaId", c.estado AS "estadoComanda",
                       i.nombre_producto AS nombre, i.precio_unitario AS precio, i.cantidad, i.nota,
                       i.anulado, i.precio_unitario * i.cantidad AS valor
                  FROM pedido_item i JOIN comanda c ON c.id = i.comanda_id
                 WHERE i.restaurante_id = :r AND c.pedido_id IN (:ids) AND (:con OR NOT i.anulado)
                 ORDER BY c.enviada_en, i.nombre_producto""")
            .param("r", r).param("ids", pedidos).param("con", conAnulados)
            .query().listOfRows();
    }

    /** Productos de varias comandas (para la pantalla de cocina). */
    public List<Map<String, Object>> itemsDeComandas(UUID r, List<UUID> comandas) {
        if (comandas.isEmpty()) return List.of();
        return jdbc.sql("""
                SELECT i.comanda_id AS "comandaId", i.nombre_producto AS nombre, i.cantidad, i.nota
                  FROM pedido_item i
                 WHERE i.restaurante_id = :r AND i.comanda_id IN (:ids) AND NOT i.anulado
                 ORDER BY i.nombre_producto""")
            .param("r", r).param("ids", comandas).query().listOfRows();
    }

    public long subtotal(UUID r, UUID pedidoId) {
        return jdbc.sql("""
                SELECT COALESCE(sum(i.precio_unitario * i.cantidad), 0)
                  FROM pedido_item i JOIN comanda c ON c.id = i.comanda_id
                 WHERE i.restaurante_id = :r AND c.pedido_id = :p AND NOT i.anulado""")
            .param("r", r).param("p", pedidoId).query(Long.class).single();
    }
}
