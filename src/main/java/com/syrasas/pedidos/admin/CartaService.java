package com.syrasas.pedidos.admin;

import com.syrasas.pedidos.comun.ApiException;
import com.syrasas.pedidos.comun.Bitacora;
import com.syrasas.pedidos.comun.Eventos;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.syrasas.pedidos.admin.AdminDtos.*;

@Service
public class CartaService {

    private final JdbcClient jdbc;
    private final Bitacora bitacora;
    private final Eventos eventos;

    public CartaService(JdbcClient jdbc, Bitacora bitacora, Eventos eventos) {
        this.jdbc = jdbc;
        this.bitacora = bitacora;
        this.eventos = eventos;
    }

    /**
     * Carta completa: categorías con sus productos y notas rápidas.
     * Los meseros la ven sin lo inactivo; el admin la ve toda para editarla.
     */
    public Map<String, Object> carta(UUID rid, boolean incluirInactivos) {
        List<Map<String, Object>> categorias = jdbc.sql("""
                SELECT id, nombre, orden, activa FROM categoria
                 WHERE restaurante_id = :r AND (activa OR :todo)
                 ORDER BY orden, nombre""")
            .param("r", rid).param("todo", incluirInactivos).query().listOfRows();
        List<Map<String, Object>> productos = jdbc.sql("""
                SELECT id, categoria_id AS "categoriaId", nombre, descripcion, precio, orden, activo
                  FROM producto WHERE restaurante_id = :r AND (activo OR :todo)
                 ORDER BY orden, nombre""")
            .param("r", rid).param("todo", incluirInactivos).query().listOfRows();
        List<Map<String, Object>> notas = jdbc.sql("""
                SELECT id, categoria_id AS "categoriaId", texto FROM nota_rapida
                 WHERE restaurante_id = :r ORDER BY orden, texto""")
            .param("r", rid).query().listOfRows();

        List<Map<String, Object>> salida = new ArrayList<>();
        for (Map<String, Object> c : categorias) {
            Map<String, Object> cat = new LinkedHashMap<>(c);
            cat.put("productos", productos.stream().filter(p -> c.get("id").equals(p.get("categoriaId"))).toList());
            cat.put("notas", notas.stream().filter(n -> c.get("id").equals(n.get("categoriaId"))).toList());
            salida.add(cat);
        }
        return Map.of("categorias", salida,
                "notasGenerales", notas.stream().filter(n -> n.get("categoriaId") == null).toList());
    }

    // ------------------------------------------------------------ categorías
    @Transactional
    public UUID crearCategoria(Sesion s, NuevaCategoria d) {
        UUID id = jdbc.sql("""
                INSERT INTO categoria (restaurante_id, nombre, orden)
                VALUES (:r, :n, COALESCE(:o, (SELECT COALESCE(max(orden), 0) + 1 FROM categoria WHERE restaurante_id = :r)))
                RETURNING id""")
            .param("r", s.restauranteId()).param("n", d.nombre().trim()).param("o", d.orden())
            .query(UUID.class).single();
        cambio(s);
        return id;
    }

    @Transactional
    public void actualizarCategoria(Sesion s, UUID id, CambioCategoria d) {
        int n = jdbc.sql("""
                UPDATE categoria SET nombre = COALESCE(:n, nombre), orden = COALESCE(:o, orden),
                       activa = COALESCE(:a, activa)
                 WHERE id = :id AND restaurante_id = :r""")
            .param("n", d.nombre()).param("o", d.orden()).param("a", d.activa())
            .param("id", id).param("r", s.restauranteId()).update();
        if (n == 0) throw ApiException.noEncontrado("La categoría");
        cambio(s);
    }

    // ------------------------------------------------------------ productos
    @Transactional
    public UUID crearProducto(Sesion s, NuevoProducto d) {
        UUID id = jdbc.sql("""
                INSERT INTO producto (restaurante_id, categoria_id, nombre, descripcion, precio, orden)
                VALUES (:r, :c, :n, :d, :p,
                        COALESCE(:o, (SELECT COALESCE(max(orden), 0) + 1 FROM producto WHERE restaurante_id = :r AND categoria_id = :c)))
                RETURNING id""")
            .param("r", s.restauranteId()).param("c", d.categoriaId()).param("n", d.nombre().trim())
            .param("d", d.descripcion()).param("p", d.precio()).param("o", d.orden())
            .query(UUID.class).single();
        cambio(s);
        return id;
    }

    @Transactional
    public void actualizarProducto(Sesion s, UUID id, CambioProducto d) {
        Long precioAntes = jdbc.sql("SELECT precio FROM producto WHERE id = :id AND restaurante_id = :r")
            .param("id", id).param("r", s.restauranteId()).query(Long.class).optional()
            .orElseThrow(() -> ApiException.noEncontrado("El producto"));
        jdbc.sql("""
                UPDATE producto SET
                  categoria_id = COALESCE(CAST(:c AS uuid), categoria_id),
                  nombre       = COALESCE(:n, nombre),
                  descripcion  = COALESCE(:d, descripcion),
                  precio       = COALESCE(:p, precio),
                  orden        = COALESCE(:o, orden),
                  activo       = COALESCE(:a, activo)
                WHERE id = :id AND restaurante_id = :r""")
            .param("c", d.categoriaId()).param("n", d.nombre()).param("d", d.descripcion())
            .param("p", d.precio()).param("o", d.orden()).param("a", d.activo())
            .param("id", id).param("r", s.restauranteId()).update();
        if (d.precio() != null && !d.precio().equals(precioAntes))
            bitacora.empleado(s, "PRECIO_CAMBIADO", Map.of("producto", id, "antes", precioAntes, "despues", d.precio()));
        cambio(s);
    }

    // ------------------------------------------------------------ notas rápidas
    @Transactional
    public UUID crearNota(Sesion s, NuevaNota d) {
        UUID id = jdbc.sql("""
                INSERT INTO nota_rapida (restaurante_id, categoria_id, texto)
                VALUES (:r, CAST(:c AS uuid), :t) RETURNING id""")
            .param("r", s.restauranteId()).param("c", d.categoriaId()).param("t", d.texto().trim())
            .query(UUID.class).single();
        cambio(s);
        return id;
    }

    @Transactional
    public void borrarNota(Sesion s, UUID id) {
        jdbc.sql("DELETE FROM nota_rapida WHERE id = :id AND restaurante_id = :r")
            .param("id", id).param("r", s.restauranteId()).update();
        cambio(s);
    }

    // ------------------------------------------------------------ importar
    /**
     * Carga una carta completa. Si la categoría o el producto ya existen (por nombre),
     * actualiza el precio; si no, los crea. No borra nada.
     */
    @Transactional
    public Map<String, Integer> importar(Sesion s, ImportarCarta d) {
        UUID r = s.restauranteId();
        int cats = 0, nuevos = 0, actualizados = 0, notas = 0, orden = 0;
        for (CategoriaImportada c : d.categorias()) {
            orden++;
            Optional<UUID> existente = jdbc.sql("SELECT id FROM categoria WHERE restaurante_id = :r AND nombre = :n")
                .param("r", r).param("n", c.nombre().trim()).query(UUID.class).optional();
            UUID cid;
            if (existente.isPresent()) {
                cid = existente.get();
                jdbc.sql("UPDATE categoria SET orden = :o, activa = TRUE WHERE id = :id")
                    .param("o", orden).param("id", cid).update();
            } else {
                cid = jdbc.sql("INSERT INTO categoria (restaurante_id, nombre, orden) VALUES (:r, :n, :o) RETURNING id")
                    .param("r", r).param("n", c.nombre().trim()).param("o", orden)
                    .query(UUID.class).single();
                cats++;
            }
            int op = 0;
            for (ProductoImportado p : c.productos()) {
                op++;
                int n = jdbc.sql("""
                        UPDATE producto SET precio = :p, descripcion = COALESCE(:d, descripcion),
                               orden = :o, activo = TRUE
                         WHERE restaurante_id = :r AND categoria_id = :c AND nombre = :n""")
                    .param("p", p.precio()).param("d", p.descripcion()).param("o", op)
                    .param("r", r).param("c", cid).param("n", p.nombre().trim()).update();
                if (n > 0) {
                    actualizados++;
                } else {
                    jdbc.sql("""
                            INSERT INTO producto (restaurante_id, categoria_id, nombre, descripcion, precio, orden)
                            VALUES (:r, :c, :n, :d, :p, :o)""")
                        .param("r", r).param("c", cid).param("n", p.nombre().trim())
                        .param("d", p.descripcion()).param("p", p.precio()).param("o", op).update();
                    nuevos++;
                }
            }
            if (c.notas() != null) notas += agregarNotas(r, cid, c.notas());
        }
        if (d.notasGenerales() != null) notas += agregarNotas(r, null, d.notasGenerales());
        bitacora.empleado(s, "CARTA_IMPORTADA", Map.of("productosNuevos", nuevos, "actualizados", actualizados));
        cambio(s);
        return Map.of("categoriasNuevas", cats, "productosNuevos", nuevos,
                "productosActualizados", actualizados, "notasNuevas", notas);
    }

    private int agregarNotas(UUID r, UUID categoriaId, List<String> textos) {
        int n = 0, orden = 0;
        for (String t : textos) {
            orden++;
            n += jdbc.sql("""
                    INSERT INTO nota_rapida (restaurante_id, categoria_id, texto, orden)
                    SELECT :r, CAST(:c AS uuid), :t, :o
                     WHERE NOT EXISTS (SELECT 1 FROM nota_rapida
                                        WHERE restaurante_id = :r AND texto = :t
                                          AND categoria_id IS NOT DISTINCT FROM CAST(:c AS uuid))""")
                .param("r", r).param("c", categoriaId).param("t", t.trim()).param("o", orden).update();
        }
        return n;
    }

    private void cambio(Sesion s) {
        eventos.enviar(s.restauranteId(), "carta", Map.of(), "carta");
    }
}
