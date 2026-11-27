package com.syrasas.pedidos.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * Tiempo real por STOMP en /ws.
 * El cliente se conecta enviando "Authorization: Bearer <token>" en el CONNECT
 * y solo puede suscribirse a /topic/r/{su-restaurante}/...
 * Canales: salon, cocina, caja, domicilios, carta, admin, mesero/{empleadoId}
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final JwtDecoder decoder;
    private final AppProperties props;

    public WebSocketConfig(JwtDecoder decoder, AppProperties props) {
        this.decoder = decoder;
        this.props = props;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOriginPatterns(props.cors().toArray(String[]::new));
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (acc == null) return message;

                if (StompCommand.CONNECT.equals(acc.getCommand())) {
                    String h = acc.getFirstNativeHeader("Authorization");
                    if (h == null || !h.startsWith("Bearer ")) throw new MessagingException("Falta el token");
                    try {
                        Jwt jwt = decoder.decode(h.substring(7));
                        acc.setUser(new JwtAuthenticationToken(jwt));
                    } catch (JwtException e) {
                        throw new MessagingException("Token no válido");
                    }
                } else if (StompCommand.SUBSCRIBE.equals(acc.getCommand())) {
                    if (!(acc.getUser() instanceof JwtAuthenticationToken t))
                        throw new MessagingException("Sin sesión");
                    String rid = t.getToken().getClaimAsString("rid");
                    String destino = acc.getDestination();
                    String base = "/topic/r/" + rid + "/";
                    if (rid == null || destino == null || !destino.startsWith(base))
                        throw new MessagingException("Canal no permitido");
                    String canal = destino.substring(base.length());
                    boolean esAdmin = "ADMIN".equals(t.getToken().getClaimAsString("rol"));
                    if (canal.startsWith("mesero/") && !esAdmin
                            && !canal.equals("mesero/" + t.getToken().getSubject()))
                        throw new MessagingException("Solo puede escuchar sus propios avisos");
                }
                return message;
            }
        });
    }
}
