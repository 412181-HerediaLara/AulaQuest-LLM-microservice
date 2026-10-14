package ar.edu.utn.frc.tup.piv.fakegateway.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración del simulador (secreto HS256 solo de laboratorio).
 * @param jwtSecret secreto HS256 compartido por fu_at y Bearer M2M
 * @param cookieMaxAgeSeconds vida de la cookie fu_at
 * @param upstreamTimeout espera máxima de un upstream
 * @param routes rutas en orden; gana la primera que coincide
 */
@ConfigurationProperties(prefix = "fake-gateway")
public record FakeGatewayProperties(
        String jwtSecret,
        long cookieMaxAgeSeconds,
        Duration upstreamTimeout,
        List<Route> routes) {

    /** Longitud mínima del secreto HS256 en bytes. */
    private static final int MIN_SECRET_BYTES = 32;

    /** Espera por defecto de un upstream, en segundos. */
    private static final long DEFAULT_UPSTREAM_TIMEOUT_SECONDS = 10;

    /**
     * Valida la configuración al arrancar.
     */
    public FakeGatewayProperties {
        if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("fake-gateway.jwt-secret debe tener al menos 32 bytes");
        }
        if (cookieMaxAgeSeconds <= 0) {
            throw new IllegalArgumentException("fake-gateway.cookie-max-age-seconds debe ser positivo");
        }
    }

    /**
     * Espera máxima de un upstream, con valor por defecto.
     *
     * @return duración configurada o la por defecto
     */
    @Override
    public Duration upstreamTimeout() {
        return upstreamTimeout == null ? Duration.ofSeconds(DEFAULT_UPSTREAM_TIMEOUT_SECONDS) : upstreamTimeout;
    }

    /**
     * Rutas configuradas, nunca nulas.
     *
     * @return copia inmutable de las rutas
     */
    @Override
    public List<Route> routes() {
        return routes == null ? List.of() : List.copyOf(routes);
    }

    /**
     * @param name nombre para logs y errores
     * @param pattern patrón Ant, por ejemplo /api/llm/**
     * @param upstream URL base; vacía significa 503
     * @param access PUBLIC no agrega identidad; PRIVATE exige credencial
     * @param audience audiencia requerida, o null
     * @param scope scope requerido, o null
     */
    public record Route(String name, String pattern, String upstream, Access access, String audience, String scope) {
    }

    /**
     * Tipo de acceso de una ruta.
     */
    public enum Access {
        /** Sin credencial ni identidad. */
        PUBLIC,
        /** Requiere fu_at o Bearer M2M. */
        PRIVATE
    }
}
