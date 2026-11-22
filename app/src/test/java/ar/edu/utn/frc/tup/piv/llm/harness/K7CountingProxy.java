package ar.edu.utn.frc.tup.piv.llm.harness;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Proxy local que cuenta cada pedido al proveedor y hace duro el tope de K7. El despliegue apunta acá en vez de al
 * proveedor, así que se cuenta lo que realmente sale por la red: cada reintento por 429 es un pedido más.
 *
 * <p>Antes de reenviar reserva un lugar bajo el tope; si el contador ya llegó al tope responde 503 sin reenviar, y
 * el pedido no cuenta. Es la última defensa: la primera es no empezar un recorrido cuyo peor caso no entra. Con el
 * proveedor falso reenvía al servidor falso; con el real, a OpenCode Go. Nunca imprime ni guarda cabeceras ni
 * cuerpos (llevan la key y los prompts).
 */
final class K7CountingProxy implements AutoCloseable {

  private static final Set<String> HOP_BY_HOP = Set.of("host", "content-length", "connection", "accept-encoding",
      "transfer-encoding", "expect", "upgrade", "keep-alive", "te", "trailer");
  private static final Duration UPSTREAM_TIMEOUT = Duration.ofMinutes(10);
  private static final int TOO_MANY_REQUESTS = 429;
  private static final int CAP_REACHED = 503;
  private static final int BAD_GATEWAY = 502;

  private final HttpServer server;
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
  private final String upstream;
  private final long cap;
  private final AtomicLong requests;
  private final AtomicLong rateLimited = new AtomicLong();
  private final AtomicLong refused = new AtomicLong();

  /**
   * @param upstreamBase URL base OpenAI-compatible a la que se reenvía, sin barra final
   * @param capParam tope duro de pedidos de toda la vida del checkpoint
   * @param alreadySpent pedidos ya gastados en corridas anteriores
   * @throws IOException si no puede abrir el puerto
   */
  K7CountingProxy(String upstreamBase, long capParam, long alreadySpent) throws IOException {
    this.upstream = upstreamBase.endsWith("/") ? upstreamBase.substring(0, upstreamBase.length() - 1) : upstreamBase;
    this.cap = capParam;
    this.requests = new AtomicLong(alreadySpent);
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    this.server.createContext("/", this::forward);
    this.server.start();
  }

  /** @return URL base que se le da al despliegue (termina en el mismo camino que la del proveedor) */
  String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
  }

  /** @return pedidos gastados en total, los de corridas anteriores incluidos */
  long requests() {
    return requests.get();
  }

  /** @return pedidos que el proveedor respondió con 429 en esta corrida */
  long rateLimited() {
    return rateLimited.get();
  }

  /** @return pedidos que el tope impidió reenviar */
  long refused() {
    return refused.get();
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void forward(HttpExchange exchange) throws IOException {
    byte[] body = exchange.getRequestBody().readAllBytes();
    if (!reserve()) {
      refused.incrementAndGet();
      respond(exchange, CAP_REACHED, "{\"error\":{\"message\":\"k7 cap reached\"}}".getBytes(StandardCharsets.UTF_8),
          "application/json");
      return;
    }
    String path = exchange.getRequestURI().getRawPath().replaceFirst("^/v1", "");
    String query = exchange.getRequestURI().getRawQuery();
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(upstream + path + (query == null ? "" : "?" + query)))
        .timeout(UPSTREAM_TIMEOUT)
        .method(exchange.getRequestMethod(), body.length == 0
            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
    exchange.getRequestHeaders().forEach((name, values) -> {
      if (!HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))) {
        values.forEach(value -> request.header(name, value));
      }
    });
    try {
      HttpResponse<byte[]> response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() == TOO_MANY_REQUESTS) {
        rateLimited.incrementAndGet();
      }
      String contentType = response.headers().firstValue("content-type").orElse("application/json");
      response.headers().map().forEach((name, values) -> {
        String lower = name.toLowerCase(Locale.ROOT);
        if (!HOP_BY_HOP.contains(lower) && !"content-type".equals(lower) && !lower.startsWith(":")) {
          values.forEach(value -> exchange.getResponseHeaders().add(name, value));
        }
      });
      respond(exchange, response.statusCode(), response.body(), contentType);
    } catch (IOException failure) {
      respond(exchange, BAD_GATEWAY, "{\"error\":{\"message\":\"upstream unreachable\"}}"
          .getBytes(StandardCharsets.UTF_8), "application/json");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      respond(exchange, BAD_GATEWAY, "{}".getBytes(StandardCharsets.UTF_8), "application/json");
    }
  }

  private boolean reserve() {
    while (true) {
      long current = requests.get();
      if (current >= cap) {
        return false;
      }
      if (requests.compareAndSet(current, current + 1)) {
        return true;
      }
    }
  }

  private static void respond(HttpExchange exchange, int status, byte[] body, String contentType)
      throws IOException {
    exchange.getResponseHeaders().set("Content-Type", contentType);
    exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
    if (body.length > 0) {
      exchange.getResponseBody().write(body);
    }
    exchange.close();
  }
}
