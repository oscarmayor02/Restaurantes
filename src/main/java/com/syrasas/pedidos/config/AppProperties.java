package com.syrasas.pedidos.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties("app")
public record AppProperties(
        String jwtSecreto,
        long jwtHorasEmpleado,
        long jwtHorasAdmin,
        List<String> cors,
        String plataformaNombre,
        String plataformaCorreo,
        String plataformaClave) {
}
