package ar.edu.utn.frc.tup.piv.fakegateway.routing;

import ar.edu.utn.frc.tup.piv.fakegateway.identity.Caller;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.ServiceCaller;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.UserCaller;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpHeaders;

/**
 * Política de cabeceras: descarta toda identidad entrante y solo inyecta la
 * derivada del llamante validado.
 */
final class HeaderPolicy {

    /** Cabeceras de identidad que jamás se aceptan del cliente. */
    static final Set<String> IDENTITY_HEADERS = Set.of(
            "x-delegated-user", "x-teacher-course-ids", "x-workbench-profile",
            "x-principal-type", "x-session-id", "x-user-id", "x-user-roles",
            "x-service-id", "x-service-scopes");

    /** Prefijos de identidad: cualquier X-User-* o X-Service-* se descarta. */
    static final Set<String> IDENTITY_PREFIXES = Set.of("x-user-", "x-service-");

    /** Cabeceras hop-by-hop (RFC 9110) que nunca cruzan el proxy. */
    private static final Set<String> HOP_BY_HOP = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer",
            "transfer-encoding", "upgrade", "content-length");

    /** Cabeceras que HttpClient o el proxy fijan, no el cliente. */
    private static final Set<String> REQUEST_ONLY_DROPS = Set.of(
            "host", "expect", "cookie", "x-request-id", "traceparent");

    private HeaderPolicy() {
    }

    /**
     * Indica si una cabecera entrante debe copiarse al upstream.
     *
     * @param name nombre de la cabecera
     * @param forwardAuthorization true solo cuando el llamante es un servicio
     *     con Bearer
     * @return true si se reenvía
     */
    static boolean forwardRequestHeader(String name, boolean forwardAuthorization) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (HOP_BY_HOP.contains(lower) || IDENTITY_HEADERS.contains(lower) || isIdentityPrefixed(lower)) {
            return false;
        }
        if (lower.equals(HttpHeaders.AUTHORIZATION.toLowerCase(Locale.ROOT))) {
            return forwardAuthorization;
        }
        return !REQUEST_ONLY_DROPS.contains(lower);
    }

    /**
     * Indica si una cabecera de respuesta del upstream debe devolverse al
     * cliente.
     *
     * @param name nombre de la cabecera
     * @return true si se reenvía
     */
    static boolean forwardResponseHeader(String name) {
        return !HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Cabeceras de identidad a inyectar según el llamante validado. Vacío si no
     * hay llamante.
     *
     * @param caller llamante validado, si existe
     * @return mapa de cabeceras de identidad
     */
    static Map<String, String> identityHeaders(Optional<Caller> caller) {
        return caller.map(HeaderPolicy::identityOf).orElse(Map.of());
    }

    private static Map<String, String> identityOf(Caller caller) {
        return switch (caller) {
            case UserCaller user -> Map.of(
                    "X-Principal-Type", "user",
                    "X-User-Id", user.userId(),
                    "X-User-Roles", String.join(",", user.roles()),
                    "X-Session-Id", user.sessionId());
            case ServiceCaller service -> Map.of(
                    "X-Principal-Type", "service",
                    "X-Service-Id", service.serviceId(),
                    "X-Service-Scopes", String.join(" ", service.scopes()));
        };
    }

    private static boolean isIdentityPrefixed(String lowerName) {
        return IDENTITY_PREFIXES.stream().anyMatch(lowerName::startsWith);
    }
}
