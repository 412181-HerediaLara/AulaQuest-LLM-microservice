package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.JwksStatusController;
import ar.edu.utn.frc.tup.piv.llm.configuration.JwksRefreshJob;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class JwksStatusControllerTest {
  private HttpServer server;
  private volatile String body = "{\"keys\":[{\"kid\":\"a\"}]}";
  private String url;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/jwks",
        ex -> {
          byte[] b = body.getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", "application/json");
          ex.sendResponseHeaders(200, b.length);
          ex.getResponseBody().write(b);
          ex.close();
        });
    server.start();
    url = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void statusMapsJobStateToEnglishResponseKeys() {
    var job = new JwksRefreshJob(RestClient.builder(), url);
    job.refrescar();
    var controller = new JwksStatusController(job);

    Map<String, Object> res = controller.status();

    assertThat(res.get("service")).isEqualTo("llm-service");
    assertThat(res.get("result")).isEqualTo("ok");
    assertThat(res.get("keys")).isEqualTo(1);
    assertThat(res.get("kids")).isEqualTo(java.util.List.of("a"));
    assertThat(res.get("updated_at")).isNotNull();
  }

  @Test
  void statusUsesExactlyTheSnakeCaseKeys() {
    var job = new JwksRefreshJob(RestClient.builder(), url);
    job.refrescar();
    var controller = new JwksStatusController(job);

    Map<String, Object> res = controller.status();

    assertThat(res.keySet())
        .containsExactlyInAnyOrder("service", "result", "keys", "kids", "updated_at")
        .doesNotContain("updatedAt");
  }
}
