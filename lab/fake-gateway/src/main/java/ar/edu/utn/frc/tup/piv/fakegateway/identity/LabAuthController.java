package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import ar.edu.utn.frc.tup.piv.fakegateway.config.FakeGatewayProperties;
import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login y logout de laboratorio: emite o borra la cookie fu_at para una persona
 * fixture.
 */
@RestController
@RequestMapping("/lab")
public final class LabAuthController {

    /** Audiencia de llm-service. */
    private static final String AUDIENCE_LLM = "llm-service";
    /** Audiencia de course-service. */
    private static final String AUDIENCE_COURSE = "course-service";
    /** Scope de laboratorio para cursos. */
    private static final String LAB_SCOPE = "course.enrollment.read";

    /** Codec HS256 de laboratorio. */
    private final Hs256Jwt jwt;
    /** Configuración del simulador. */
    private final FakeGatewayProperties properties;
    /** Reloj para iat y exp. */
    private final Clock clock;

    /**
     * Crea el controlador.
     *
     * @param codec codec HS256 de laboratorio
     * @param settings configuración (vida de la cookie)
     * @param clockSource reloj para iat y exp
     */
    public LabAuthController(Hs256Jwt codec, FakeGatewayProperties settings, Clock clockSource) {
        this.jwt = codec;
        this.properties = settings;
        this.clock = clockSource;
    }

    /**
     * Emite fu_at (HttpOnly, SameSite=Lax) para la persona elegida.
     *
     * @param request persona fixture a usar
     * @return 200 con la cookie y los datos visibles de la sesión
     */
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        LabPersona persona = LabPersona.findById(request.personaId())
                .orElseThrow(() -> new GatewayException(HttpStatus.BAD_REQUEST, "Persona fixture desconocida"));
        String sessionId = UUID.randomUUID().toString();
        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = Map.of(
                "sub", persona.userId().toString(),
                "roles", persona.roles(),
                "sid", sessionId,
                "aud", List.of(AUDIENCE_LLM, AUDIENCE_COURSE),
                "scope", LAB_SCOPE,
                "token_use", "user",
                "iat", now,
                "exp", now + properties.cookieMaxAgeSeconds());
        ResponseCookie cookie = sessionCookie(jwt.issue(claims), Duration.ofSeconds(properties.cookieMaxAgeSeconds()));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(new LoginResponse(persona.userId().toString(), persona.roles(), sessionId));
    }

    /**
     * Borra la cookie fu_at.
     *
     * @return 204 con la cookie expirada
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        ResponseCookie cookie = sessionCookie("", Duration.ZERO);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }

    private static ResponseCookie sessionCookie(String value, Duration maxAge) {
        return ResponseCookie.from(CredentialResolver.USER_COOKIE, value)
                .httpOnly(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    /**
     * Cuerpo de POST /lab/login.
     *
     * @param personaId id de la persona fixture
     */
    public record LoginRequest(@NotBlank String personaId) {
    }

    /**
     * Respuesta de POST /lab/login.
     *
     * @param sub UUID de la persona
     * @param roles roles emitidos
     * @param sid identificador de la sesión
     */
    public record LoginResponse(String sub, List<String> roles, String sid) {
    }
}
