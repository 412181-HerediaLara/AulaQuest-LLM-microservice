package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Job del well-known (JWKS) — rev 11. Demuestra que el micro resuelve el
 * `.well-known/jwks.json` de users-service. */
@Component
public class JwksRefreshJob {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(JwksRefreshJob.class);

  /** Cliente HTTP usado para resolver el JWKS de users-service. */
  private final RestClient http;
  /** URL del endpoint `.well-known/jwks.json` de users-service. */
  private final String jwksUrl;
  /** Último resultado conocido del refresco, expuesto vía {@link #estado()}. */
  private final AtomicReference<Estado> estadoActual =
      new AtomicReference<>(new Estado("nunca", 0, List.of(), null));

  /** @param builder builder a partir del cual se construye el cliente HTTP
   * @param jwksUrlParam URL del JWKS a resolver periódicamente */
  public JwksRefreshJob(
      RestClient.Builder builder,
      @Value("${app.jwks-url:http://users-service:8082/.well-known/jwks.json}") String jwksUrlParam) {
    this.http = builder.build();
    this.jwksUrl = jwksUrlParam;
  }

  /** Resuelve el JWKS de users-service y actualiza {@link #estadoActual}; en caso de
   * fallo conserva las claves previas y registra el motivo del error. No hay
   * puntos de extensión pensados para subclases. */
  @Scheduled(fixedDelayString = "${app.jwks-refresh-ms:300000}")
  public void refrescar() {
    try {
      @SuppressWarnings("unchecked")
      Map<String, Object> jwks = http.get().uri(jwksUrl).retrieve().body(Map.class);
      List<?> keys = jwks == null ? List.of() : (List<?>) jwks.getOrDefault("keys", List.of());
      List<String> kids =
          keys.stream()
              .filter(Map.class::isInstance)
              .map(m -> String.valueOf(((Map<?, ?>) m).get("kid")))
              .sorted()
              .toList();
      estadoActual.set(new Estado("ok", keys.size(), kids, Instant.now().toString()));
      LOG.info("JWKS ok keys={} kids={}", keys.size(), kids);
    } catch (Exception e) {
      LOG.warn("JWKS fallo url={}", jwksUrl, e);
      Estado anterior = estadoActual.get();
      estadoActual.set(
          new Estado(
              "fallo: " + e.getMessage(),
              anterior.cantidad(),
              anterior.kids(),
              anterior.actualizadoEn()));
    }
  }

  /** @return el último resultado conocido del refresco del JWKS */
  public Estado estado() {
    return estadoActual.get();
  }

  public record Estado(String resultado, int cantidad, List<String> kids, String actualizadoEn) { }
}
