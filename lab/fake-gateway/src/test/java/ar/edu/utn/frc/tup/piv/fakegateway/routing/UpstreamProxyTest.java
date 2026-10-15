package ar.edu.utn.frc.tup.piv.fakegateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.fakegateway.config.FakeGatewayProperties;
import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class UpstreamProxyTest {

    private static final String SECRET = "lab-only-test-secret-0123456789abcdef";

    @Test
    void requestTracingHeadersAreNotForwardedFromClientForSecondCopy() {
        assertThat(HeaderPolicy.forwardRequestHeader("traceparent", false)).isFalse();
        assertThat(HeaderPolicy.forwardRequestHeader("X-Request-Id", false)).isFalse();
        assertThat(HeaderPolicy.forwardRequestHeader("Accept", false)).isTrue();
    }

    @Test
    void blankUpstreamIs503() {
        UpstreamProxy proxy = proxy(Duration.ofSeconds(5));

        assertStatus(proxy, "", HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void refusedConnectionIs503() throws IOException {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0)) {
            closedPort = probe.getLocalPort();
        }

        assertStatus(proxy(Duration.ofSeconds(5)), "http://127.0.0.1:" + closedPort, HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void invalidHttpResponseIs502() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread responder = Thread.ofVirtual().start(() -> answerWith(server, "esto no es http\r\n\r\n"));
            try {
                assertStatus(proxy(Duration.ofSeconds(5)), "http://127.0.0.1:" + server.getLocalPort(),
                        HttpStatus.BAD_GATEWAY);
            } finally {
                responder.join();
            }
        }
    }

    @Test
    void stalledUpstreamTimesOutAs503() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            AtomicReference<Socket> held = new AtomicReference<>();
            Thread holder = Thread.ofVirtual().start(() -> {
                try {
                    held.set(server.accept());
                    Thread.sleep(Duration.ofSeconds(3));
                } catch (IOException | InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            try {
                assertStatus(proxy(Duration.ofMillis(200)), "http://127.0.0.1:" + server.getLocalPort(),
                        HttpStatus.SERVICE_UNAVAILABLE);
            } finally {
                holder.interrupt();
                holder.join();
                if (held.get() != null) {
                    held.get().close();
                }
            }
        }
    }

    private static void answerWith(ServerSocket server, String raw) {
        try (Socket client = server.accept(); OutputStream out = client.getOutputStream()) {
            client.getInputStream().read(new byte[1024]);
            out.write(raw.getBytes(StandardCharsets.US_ASCII));
            out.flush();
        } catch (IOException ex) {
            throw new IllegalStateException("El respondedor de prueba falló", ex);
        }
    }

    private static UpstreamProxy proxy(Duration timeout) {
        return new UpstreamProxy(new FakeGatewayProperties(SECRET, 60, timeout, null));
    }

    private static void assertStatus(UpstreamProxy proxy, String upstream, HttpStatus expected) {
        FakeGatewayProperties.Route route = new FakeGatewayProperties.Route(
                "prueba", "/api/llm/**", upstream, FakeGatewayProperties.Access.PUBLIC, null, null);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/llm/v1/x");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> proxy.forward(request, response, route, Optional.empty()))
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.getStatus()).isEqualTo(expected));
    }
}
