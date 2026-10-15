package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Resuelve el llamante a partir de la cabecera Authorization (Bearer M2M) o la
 * cookie fu_at.
 * Si llega un Bearer, gana sobre la cookie: el resultado nunca mezcla ambos.
 */
@Component
public final class CredentialResolver {

    /** Nombre de la cookie de sesión de persona. */
    public static final String USER_COOKIE = "fu_at";

    /** Prefijo del esquema Bearer. */
    private static final String BEARER_PREFIX = "Bearer ";
    /** Claim que distingue fu_at de Bearer M2M. */
    private static final String TOKEN_USE = "token_use";
    /** Valor de token_use para personas. */
    private static final String TOKEN_USE_USER = "user";
    /** Valor de token_use para servicios. */
    private static final String TOKEN_USE_SERVICE = "service";

    /** Codec HS256 de laboratorio. */
    private final Hs256Jwt jwt;

    /**
     * Crea el resolutor.
     *
     * @param codec codec HS256 de laboratorio
     */
    public CredentialResolver(Hs256Jwt codec) {
        this.jwt = codec;
    }

    /**
     * Identifica al llamante de la petición.
     *
     * @param request petición entrante
     * @return el llamante, o vacío si no hay ninguna credencial
     * @throws GatewayException 401 si la credencial presentada es inválida
     */
    public Optional<Caller> resolve(HttpServletRequest request) {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null) {
            if (!authorization.startsWith(BEARER_PREFIX)) {
                throw new GatewayException(HttpStatus.UNAUTHORIZED, "Authorization debe usar el esquema Bearer");
            }
            return Optional.of(service(authorization.substring(BEARER_PREFIX.length()).trim()));
        }
        return userCookie(request).map(this::user);
    }

    private Optional<String> userCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        return Arrays.stream(cookies)
                .filter(cookie -> USER_COOKIE.equals(cookie.getName()) && !cookie.getValue().isBlank())
                .map(Cookie::getValue)
                .findFirst();
    }

    private UserCaller user(String token) {
        Map<String, Object> claims = verifiedClaims(token, TOKEN_USE_USER);
        return new UserCaller(
                claimString(claims, "sub"),
                stringList(claims.get("roles")),
                claimString(claims, "sid"),
                audiences(claims),
                scopes(claims));
    }

    private ServiceCaller service(String token) {
        Map<String, Object> claims = verifiedClaims(token, TOKEN_USE_SERVICE);
        return new ServiceCaller(claimString(claims, "sub"), audiences(claims), scopes(claims));
    }

    private Map<String, Object> verifiedClaims(String token, String expectedUse) {
        Map<String, Object> claims = jwt.verify(token);
        if (!expectedUse.equals(claims.get(TOKEN_USE))) {
            throw new GatewayException(HttpStatus.UNAUTHORIZED, "Credencial de tipo incorrecto para esta vía");
        }
        return claims;
    }

    private static String claimString(Map<String, Object> claims, String name) {
        Object value = claims.get(name);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new GatewayException(HttpStatus.UNAUTHORIZED, "Token sin claim " + name);
        }
        return text;
    }

    private static Set<String> audiences(Map<String, Object> claims) {
        return new LinkedHashSet<>(stringList(claims.get("aud")));
    }

    private static Set<String> scopes(Map<String, Object> claims) {
        Object scope = claims.get("scope");
        if (!(scope instanceof String text)) {
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.asList(text.trim().split("\\s+")));
    }

    private static List<String> stringList(Object value) {
        if (value instanceof String text) {
            return List.of(text);
        }
        if (value instanceof Collection<?> items) {
            return items.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        return List.of();
    }
}
