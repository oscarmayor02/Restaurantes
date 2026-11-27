package com.syrasas.pedidos.plataforma;

import com.syrasas.pedidos.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Crea al dueño de la plataforma la primera vez que arranca el sistema. */
@Component
public class BootstrapPlataforma implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapPlataforma.class);

    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final AppProperties props;

    public BootstrapPlataforma(JdbcClient jdbc, PasswordEncoder encoder, AppProperties props) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        long hay = jdbc.sql("SELECT count(*) FROM plataforma_admin").query(Long.class).single();
        if (hay > 0) return;
        String correo = props.plataformaCorreo();
        String clave = props.plataformaClave();
        if (correo == null || correo.isBlank() || clave == null || clave.length() < 10) {
            log.warn("No hay dueño de plataforma. Defina PLATAFORMA_CORREO y PLATAFORMA_CLAVE (mínimo 10 caracteres) y reinicie.");
            return;
        }
        jdbc.sql("INSERT INTO plataforma_admin (nombre, correo, clave_hash) VALUES (:n, lower(:c), :h)")
            .param("n", props.plataformaNombre()).param("c", correo).param("h", encoder.encode(clave))
            .update();
        log.info("Dueño de plataforma creado: {}", correo);
    }
}
