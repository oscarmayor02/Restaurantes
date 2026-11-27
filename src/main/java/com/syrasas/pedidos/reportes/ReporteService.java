package com.syrasas.pedidos.reportes;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Lo que ve Christian en Administración. Las ventas se cuentan por la hora
 * del cobro, en la zona horaria del restaurante. "ventas" es sin propina.
 */
@Service
public class ReporteService {

    private final JdbcClient jdbc;

    public ReporteService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> resumen(Sesion s, String periodo, LocalDate fecha) {
        UUID r = s.restauranteId();
        String zona = jdbc.sql("SELECT zona_horaria FROM restaurante WHERE id = :r")
            .param("r", r).query(String.class).single();
        ZoneId z = ZoneId.of(zona);
        LocalDate dia = fecha != null ? fecha : LocalDate.now(z);

        LocalDate ini, fin;
        switch (periodo) {
            case "dia" -> { ini = dia; fin = dia.plusDays(1); }
            case "semana" -> { ini = dia.minusDays(6); fin = dia.plusDays(1); }
            case "mes" -> { ini = dia.withDayOfMonth(1); fin = ini.plusMonths(1); }
            default -> throw ApiException.invalido("El periodo debe ser dia, semana o mes");
        }
        OffsetDateTime desde = ini.atStartOfDay(z).toOffsetDateTime();
        OffsetDateTime hasta = fin.atStartOfDay(z).toOffsetDateTime();

        Map<String, Object> totales = jdbc.sql("""
                SELECT COALESCE(sum(subtotal), 0) AS ventas, COALESCE(sum(propina), 0) AS propinas,
                       COALESCE(sum(total), 0) AS recaudado, count(*) AS pedidos
                  FROM pago WHERE restaurante_id = :r AND cobrado_en >= :d AND cobrado_en < :h""")
            .param("r", r).param("d", desde).param("h", hasta).query().singleRow();
        long ventas = ((Number) totales.get("ventas")).longValue();
        long pedidos = ((Number) totales.get("pedidos")).longValue();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("periodo", periodo);
        out.put("desde", ini);
        out.put("hasta", fin.minusDays(1));
        out.put("ventas", ventas);
        out.put("propinas", totales.get("propinas"));
        out.put("recaudado", totales.get("recaudado"));
        out.put("pedidos", pedidos);
        out.put("ticketPromedio", pedidos == 0 ? 0 : Math.round((double) ventas / pedidos));

        out.put("porTipo", jdbc.sql("""
                SELECT p.tipo, count(*) AS pedidos, sum(g.subtotal) AS ventas
                  FROM pago g JOIN pedido p ON p.id = g.pedido_id
                 WHERE g.restaurante_id = :r AND g.cobrado_en >= :d AND g.cobrado_en < :h
                 GROUP BY p.tipo""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("porMetodo", jdbc.sql("""
                SELECT metodo, count(*) AS pagos, sum(total) AS valor
                  FROM pago WHERE restaurante_id = :r AND cobrado_en >= :d AND cobrado_en < :h
                 GROUP BY metodo ORDER BY valor DESC""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("porCategoria", jdbc.sql("""
                SELECT cat.nombre AS categoria, sum(i.precio_unitario * i.cantidad) AS valor
                  FROM pago g
                  JOIN comanda c ON c.pedido_id = g.pedido_id
                  JOIN pedido_item i ON i.comanda_id = c.id AND NOT i.anulado
                  JOIN producto pr ON pr.id = i.producto_id
                  JOIN categoria cat ON cat.id = pr.categoria_id
                 WHERE g.restaurante_id = :r AND g.cobrado_en >= :d AND g.cobrado_en < :h
                 GROUP BY cat.nombre ORDER BY valor DESC""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("porMesero", jdbc.sql("""
                SELECT e.nombre AS mesero, count(*) AS pedidos, sum(g.subtotal) AS ventas, sum(g.propina) AS propinas
                  FROM pago g JOIN pedido p ON p.id = g.pedido_id JOIN empleado e ON e.id = p.mesero_id
                 WHERE g.restaurante_id = :r AND g.cobrado_en >= :d AND g.cobrado_en < :h
                 GROUP BY e.nombre ORDER BY ventas DESC""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("masVendidos", jdbc.sql("""
                SELECT i.nombre_producto AS nombre, sum(i.cantidad) AS cantidad,
                       sum(i.precio_unitario * i.cantidad) AS valor
                  FROM pago g
                  JOIN comanda c ON c.pedido_id = g.pedido_id
                  JOIN pedido_item i ON i.comanda_id = c.id AND NOT i.anulado
                 WHERE g.restaurante_id = :r AND g.cobrado_en >= :d AND g.cobrado_en < :h
                 GROUP BY i.nombre_producto ORDER BY cantidad DESC, valor DESC LIMIT 10""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("porHora", jdbc.sql("""
                SELECT CAST(extract(hour FROM g.cobrado_en AT TIME ZONE :z) AS int) AS hora,
                       count(*) AS pedidos, sum(g.subtotal) AS ventas
                  FROM pago g
                 WHERE g.restaurante_id = :r AND g.cobrado_en >= :d AND g.cobrado_en < :h
                 GROUP BY 1 ORDER BY 1""")
            .param("z", zona).param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("anulaciones", jdbc.sql("""
                SELECT a.creado_en AS fecha, i.nombre_producto AS producto, i.cantidad, a.valor, a.motivo,
                       m.numero AS mesa, p.cliente_nombre AS cliente,
                       sol.nombre AS "pidio", aut.nombre AS "autorizo"
                  FROM anulacion a
                  JOIN pedido_item i ON i.id = a.pedido_item_id
                  JOIN comanda c ON c.id = i.comanda_id
                  JOIN pedido p ON p.id = c.pedido_id
                  LEFT JOIN mesa m ON m.id = p.mesa_id
                  JOIN empleado sol ON sol.id = a.solicitado_por
                  JOIN empleado aut ON aut.id = a.autorizado_por
                 WHERE a.restaurante_id = :r AND a.creado_en >= :d AND a.creado_en < :h
                 ORDER BY a.creado_en DESC""")
            .param("r", r).param("d", desde).param("h", hasta).query().listOfRows());

        out.put("ahora", jdbc.sql("""
                SELECT (SELECT count(*) FROM pedido WHERE restaurante_id = :r AND estado = 'ABIERTO' AND tipo = 'MESA') AS "mesasOcupadas",
                       (SELECT count(*) FROM mesa WHERE restaurante_id = :r AND activa) AS "mesasTotal",
                       (SELECT count(*) FROM pedido WHERE restaurante_id = :r AND estado = 'ABIERTO' AND tipo = 'DOMICILIO') AS "domiciliosAbiertos"
                """).param("r", r).query().singleRow());
        return out;
    }
}
