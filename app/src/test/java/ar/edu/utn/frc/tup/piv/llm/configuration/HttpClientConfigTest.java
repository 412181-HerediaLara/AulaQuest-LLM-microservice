package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class HttpClientConfigTest {
  private HttpServer server;

  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    if (server != null) {
      server.stop(0);
    }
  }

  private RestClient client(AtomicReference<com.sun.net.httpserver.Headers> seen) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/x",
        ex -> {
          seen.set(ex.getRequestHeaders());
          ex.sendResponseHeaders(204, -1);
          ex.close();
        });
    server.start();
    var config = new HttpClientConfig();
    var builder = RestClient.builder();
    config.gatewayTimeouts(1500, 3000).customize(builder);
    return config.gatewayRestClient(
        builder, "http://127.0.0.1:" + server.getAddress().getPort());
  }

  @Test
  void propagatesTraceHeadersFromIncomingRequest() throws Exception {
    var seen = new AtomicReference<com.sun.net.httpserver.Headers>();
    var rc = client(seen);
    var req = new MockHttpServletRequest();
    req.addHeader("traceparent", "00-abc-def-01");
    req.addHeader(IdentityHeaders.REQUEST_ID, "req-1");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

    rc.get().uri("/x").retrieve().toBodilessEntity();

    assertThat(seen.get().getFirst("traceparent")).isEqualTo("00-abc-def-01");
    assertThat(seen.get().getFirst(IdentityHeaders.REQUEST_ID)).isEqualTo("req-1");
  }

  @Test
  void skipsBlankOrMissingHeaders() throws Exception {
    var seen = new AtomicReference<com.sun.net.httpserver.Headers>();
    var rc = client(seen);
    var req = new MockHttpServletRequest();
    req.addHeader("traceparent", "  ");
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

    rc.get().uri("/x").retrieve().toBodilessEntity();

    assertThat(seen.get().getFirst("traceparent")).isNull();
    assertThat(seen.get().getFirst(IdentityHeaders.REQUEST_ID)).isNull();
  }

  @Test
  void worksWithoutIncomingRequestContext() throws Exception {
    var seen = new AtomicReference<com.sun.net.httpserver.Headers>();
    var rc = client(seen);
    rc.get().uri("/x").retrieve().toBodilessEntity();
    assertThat(seen.get().getFirst("traceparent")).isNull();
  }

  @Test
  void bootProvidesIndependentBuildersWithTheConfiguredReadTimeout() throws Exception {
    var release = new CountDownLatch(1);
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/slow", exchange -> {
      try {
        release.await(5, TimeUnit.SECONDS);
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      } finally {
        exchange.close();
      }
    });
    server.start();
    String url = "http://127.0.0.1:" + server.getAddress().getPort();
    try {
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class))
          .withUserConfiguration(HttpClientConfig.class)
          .withPropertyValues("app.http.read-timeout-ms=100", "app.gateway-url=" + url)
          .run(context -> {
            assertThat(context).hasNotFailed();
            var first = context.getBean(RestClient.Builder.class);
            var second = context.getBean(RestClient.Builder.class);
            assertThat(first).isNotSameAs(second);
            assertThatThrownBy(() -> first.baseUrl(url).build().get().uri("/slow")
                .retrieve().toBodilessEntity()).isInstanceOf(ResourceAccessException.class);
            assertThatThrownBy(() -> context.getBean("gatewayRestClient", RestClient.class)
                .get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class);
          });
    } finally {
      release.countDown();
    }
  }

  @Test
  void refusesUnlimitedOrNegativeTimeouts() {
    var config = new HttpClientConfig();
    assertThatThrownBy(() -> config.gatewayTimeouts(0, 1000))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> config.gatewayTimeouts(-1, 1000))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> config.gatewayTimeouts(1000, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> config.gatewayTimeouts(1000, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
