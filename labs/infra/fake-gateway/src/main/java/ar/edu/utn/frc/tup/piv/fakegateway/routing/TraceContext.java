package ar.edu.utn.frc.tup.piv.fakegateway.routing;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Conserva o genera traceparent (W3C) y X-Request-Id para cada petición
 * proxied.
 */
final class TraceContext {

    /** Cabecera W3C de trazabilidad. */
    static final String TRACEPARENT = "traceparent";

    /** Cabecera de correlación de la plataforma. */
    static final String REQUEST_ID = "X-Request-Id";

    /** Formato W3C versión 00. */
    private static final Pattern TRACEPARENT_PATTERN = Pattern.compile("^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$");
    /** Formato seguro de X-Request-Id. */
    private static final Pattern REQUEST_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,128}$");
    /** Bytes del trace-id. */
    private static final int TRACE_ID_BYTES = 16;
    /** Bytes del parent-id. */
    private static final int SPAN_ID_BYTES = 8;
    /** Generador de identificadores. */
    private static final SecureRandom RANDOM = new SecureRandom();

    private TraceContext() {
    }

    /**
     * Devuelve el traceparent entrante si es válido; si no, genera uno nuevo.
     *
     * @param incoming valor recibido, puede ser nulo
     * @return traceparent válido
     */
    static String traceparentFor(String incoming) {
        if (incoming != null && TRACEPARENT_PATTERN.matcher(incoming).matches()) {
            return incoming;
        }
        return "00-" + randomHex(TRACE_ID_BYTES) + "-" + randomHex(SPAN_ID_BYTES) + "-01";
    }

    /**
     * Devuelve el X-Request-Id entrante si es válido; si no, genera uno nuevo.
     *
     * @param incoming valor recibido, puede ser nulo
     * @return identificador de petición válido
     */
    static String requestIdFor(String incoming) {
        if (incoming != null && REQUEST_ID_PATTERN.matcher(incoming).matches()) {
            return incoming;
        }
        return randomHex(TRACE_ID_BYTES);
    }

    private static String randomHex(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        return HexFormat.of().formatHex(buffer);
    }
}
