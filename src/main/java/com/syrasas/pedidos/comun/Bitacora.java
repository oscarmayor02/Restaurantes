package com.syrasas.pedidos.comun;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.syrasas.pedidos.seguridad.Sesion;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/** Registro de acciones importantes, para soporte y para resolver dudas. */
@Component
public class Bitacora {

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public Bitacora(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void empleado(Sesion s, String accion, Map<String, ?> detalle) {
        registrar(s.restauranteId(), "EMPLEADO", s.empleadoId(), accion, detalle);
    }

    public void registrar(UUID restauranteId, String actorTipo, UUID actorId, String accion, Map<String, ?> detalle) {
        String d;
        try {
            d = json.writeValueAsString(detalle);
        } catch (JsonProcessingException e) {
            d = "{}";
        }
        jdbc.sql("""
                INSERT INTO bitacora (restaurante_id, actor_tipo, actor_id, accion, detalle)
                VALUES (CAST(:r AS uuid), :t, CAST(:a AS uuid), :acc, CAST(:d AS jsonb))""")
            .param("r", restauranteId).param("t", actorTipo).param("a", actorId)
            .param("acc", accion).param("d", d)
            .update();
    }
}
