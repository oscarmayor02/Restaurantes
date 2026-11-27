package com.syrasas.pedidos.comun;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Frena a quien prueba claves o PIN a la fuerza: 5 fallos en 5 minutos
 * bloquean esa llave durante el resto de la ventana.
 * Vive en memoria: basta para un solo servidor.
 */
@Component
public class LimiteIntentos {

    private static final int MAX_FALLOS = 5;
    private final Map<String, Deque<Instant>> fallos = new ConcurrentHashMap<>();

    public void verificar(String llave) {
        Deque<Instant> d = fallos.get(llave);
        if (d == null) return;
        synchronized (d) {
            limpiar(d);
            if (d.size() >= MAX_FALLOS)
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Demasiados intentos fallidos. Espere unos minutos.");
        }
    }

    public void fallo(String llave) {
        Deque<Instant> d = fallos.computeIfAbsent(llave, k -> new ArrayDeque<>());
        synchronized (d) {
            limpiar(d);
            d.addLast(Instant.now());
        }
    }

    public void exito(String llave) {
        fallos.remove(llave);
    }

    private static void limpiar(Deque<Instant> d) {
        Instant limite = Instant.now().minus(5, ChronoUnit.MINUTES);
        while (!d.isEmpty() && d.peekFirst().isBefore(limite)) d.pollFirst();
    }
}
