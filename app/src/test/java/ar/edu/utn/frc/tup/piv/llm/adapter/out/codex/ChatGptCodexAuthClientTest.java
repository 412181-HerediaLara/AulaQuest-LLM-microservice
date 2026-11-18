package ar.edu.utn.frc.tup.piv.llm.adapter.out.codex;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChatGptCodexAuthPort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/** Verifica la consulta del estado de autorización del dispositivo: pendiente,
 * vencida, completada y fallo del proveedor, sin exponer el cuerpo recibido. */
class ChatGptCodexAuthClientTest {
  /** Cuerpo falso que el test usa para comprobar que no se filtra. */
  private static final String PROVIDER_BODY = "fake-provider-body";
  /** Ruta de la consulta del estado. */
  private static final String DEVICE_TOKEN_PATH = "/api/accounts/deviceauth/token";

  private HttpServer server;
  private volatile int status;
  private volatile String body;
  private ChatGptCodexAuthClient client;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(DEVICE_TOKEN_PATH, exchange -> {
      byte[] payload = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, payload.length);
      exchange.getResponseBody().write(payload);
      exchange.close();
    });
    server.start();
    String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    client = new ChatGptCodexAuthClient(RestClient.builder(), baseUrl, "test-client", new ObjectMapper(),
        Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC));
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void pollAuthorizationReturnsEmptyWhilePending() {
    status = 403;
    body = "{\"error\":\"authorization_pending\"}";

    assertThat(client.pollAuthorization("device", "user")).isEmpty();
  }

  @Test
  void pollAuthorizationReportsExpiryWithoutLeakingTheBody() {
    status = 404;
    body = PROVIDER_BODY;

    assertThatThrownBy(() -> client.pollAuthorization("device", "user"))
        .isInstanceOf(ProviderException.class)
        .satisfies(failure -> assertThat(((ProviderException) failure).code())
            .isEqualTo(ChatGptCodexAuthPort.AUTHORIZATION_EXPIRED))
        .hasMessageNotContaining(PROVIDER_BODY);
  }

  @Test
  void pollAuthorizationReturnsTheGrantWhenCompleted() {
    status = 200;
    body = "{\"authorization_code\":\"c\",\"code_verifier\":\"v\"}";

    assertThat(client.pollAuthorization("device", "user"))
        .contains(new ChatGptCodexAuthPort.Grant("c", "v"));
  }

  @Test
  void pollAuthorizationReportsProviderFailure() {
    status = 500;
    body = "{}";

    assertThatThrownBy(() -> client.pollAuthorization("device", "user"))
        .isInstanceOf(ProviderException.class)
        .satisfies(failure -> assertThat(((ProviderException) failure).code())
            .isEqualTo("CHATGPT_CODEX_AUTH_FAILED"));
  }
}
