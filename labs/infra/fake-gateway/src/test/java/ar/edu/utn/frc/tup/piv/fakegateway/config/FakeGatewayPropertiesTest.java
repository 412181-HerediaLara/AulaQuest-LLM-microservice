package ar.edu.utn.frc.tup.piv.fakegateway.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class FakeGatewayPropertiesTest {

    private static final String SECRET = "lab-only-test-secret-0123456789abcdef";

    @Test
    void shortSecretIsRejectedAtStartup() {
        assertThatThrownBy(() -> new FakeGatewayProperties("corto", 60, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void nonPositiveCookieLifetimeIsRejected() {
        assertThatThrownBy(() -> new FakeGatewayProperties(SECRET, 0, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingTimeoutAndRoutesFallBackToDefaults() {
        FakeGatewayProperties properties = new FakeGatewayProperties(SECRET, 60, null, null);

        assertThat(properties.upstreamTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(properties.routes()).isEmpty();
    }
}
