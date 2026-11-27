package com.syrasas.pedidos.seguridad;

import com.syrasas.pedidos.config.AppProperties;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final AppProperties props;

    public TokenService(JwtEncoder encoder, AppProperties props) {
        this.encoder = encoder;
        this.props = props;
    }

    public String plataforma(UUID id, String nombre) {
        return emitir(id, Map.of("rol", "PLATAFORMA", "nombre", nombre), props.jwtHorasAdmin());
    }

    /** Token de un empleado. equipoId es null cuando el admin entra con correo desde cualquier lugar. */
    public String empleado(UUID restauranteId, UUID empleadoId, String rol, String nombre,
                           UUID equipoId, boolean debeCambiarClave) {
        Map<String, Object> c = new HashMap<>();
        c.put("rid", restauranteId.toString());
        c.put("rol", rol);
        c.put("nombre", nombre);
        if (equipoId != null) c.put("eq", equipoId.toString());
        if (debeCambiarClave) c.put("cambiarClave", true);
        long horas = equipoId == null ? props.jwtHorasAdmin() : props.jwtHorasEmpleado();
        return emitir(empleadoId, c, horas);
    }

    private String emitir(UUID sujeto, Map<String, Object> claims, long horas) {
        Instant ahora = Instant.now();
        JwtClaimsSet.Builder b = JwtClaimsSet.builder()
                .issuer("pedidos")
                .subject(sujeto.toString())
                .issuedAt(ahora)
                .expiresAt(ahora.plus(horas, ChronoUnit.HOURS));
        claims.forEach(b::claim);
        JwsHeader cabecera = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(cabecera, b.build())).getTokenValue();
    }
}
