package com.syrasas.pedidos.comun;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Avisa en tiempo real que algo cambió. Los mensajes son livianos
 * ({"tipo": "...", ...}); el cliente vuelve a pedir lo que necesite.
 * Si hay una transacción abierta, el aviso sale solo después del commit,
 * así nadie recibe un aviso de algo que terminó revirtiéndose.
 */
@Component
public class Eventos {

    private final SimpMessagingTemplate ws;

    public Eventos(SimpMessagingTemplate ws) {
        this.ws = ws;
    }

    public void enviar(UUID restauranteId, String tipo, Map<String, ?> datos, String... canales) {
        Map<String, Object> msg = new HashMap<>(datos);
        msg.put("tipo", tipo);
        Runnable envio = () -> {
            for (String canal : canales) ws.convertAndSend("/topic/r/" + restauranteId + "/" + canal, msg);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() { envio.run(); }
            });
        } else {
            envio.run();
        }
    }
}
