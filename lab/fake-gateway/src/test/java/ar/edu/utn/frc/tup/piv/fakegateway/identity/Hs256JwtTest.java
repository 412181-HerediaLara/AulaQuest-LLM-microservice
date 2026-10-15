package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class Hs256JwtTest {

    private static final String SECRET = "lab-only-test-secret-0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-10-10T12:00:00Z");
    private final Hs256Jwt jwt = new Hs256Jwt(SECRET, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issuedTokenVerifiesAndReturnsClaims() {
        String token = jwt.issue(Map.of("sub", "u-1", "exp", NOW.getEpochSecond() + 60));

        Map<String, Object> claims = jwt.verify(token);

        assertThat(claims).containsEntry("sub", "u-1");
    }

    @Test
    void tamperedPayloadIsRejected() {
        String token = jwt.issue(Map.of("sub", "u-1", "exp", NOW.getEpochSecond() + 60));
        String[] parts = token.split("\\.");
        String forgedPayload = encode("{\"sub\":\"admin\",\"exp\":" + (NOW.getEpochSecond() + 60) + "}");

        assertUnauthorized(parts[0] + "." + forgedPayload + "." + parts[2]);
    }

    @Test
    void tokenSignedWithOtherSecretIsRejected() {
        Hs256Jwt other = new Hs256Jwt("another-lab-secret-that-is-long-enough-123", Clock.fixed(NOW, ZoneOffset.UTC));
        String token = other.issue(Map.of("sub", "u-1", "exp", NOW.getEpochSecond() + 60));

        assertUnauthorized(token);
    }

    @Test
    void algNoneIsRejected() {
        String header = encode("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        String payload = encode("{\"sub\":\"u-1\",\"exp\":" + (NOW.getEpochSecond() + 60) + "}");

        assertUnauthorized(header + "." + payload + ".");
    }

    @Test
    void expiredTokenIsRejected() {
        String token = jwt.issue(Map.of("sub", "u-1", "exp", NOW.getEpochSecond()));

        assertUnauthorized(token);
    }

    @Test
    void tokenWithoutExpIsRejected() {
        String token = jwt.issue(Map.of("sub", "u-1"));

        assertUnauthorized(token);
    }

    @Test
    void wrongSegmentCountIsRejected() {
        assertUnauthorized("only.two");
    }

    @Test
    void invalidBase64IsRejected() {
        assertUnauthorized("@@@.@@@.@@@");
    }

    @Test
    void headerThatIsNotJsonIsRejected() {
        String header = encode("not-json");
        String payload = encode("{\"exp\":" + (NOW.getEpochSecond() + 60) + "}");

        assertUnauthorized(header + "." + payload + ".sig");
    }

    private static String encode(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private void assertUnauthorized(String token) {
        assertThatThrownBy(() -> jwt.verify(token))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }
}
