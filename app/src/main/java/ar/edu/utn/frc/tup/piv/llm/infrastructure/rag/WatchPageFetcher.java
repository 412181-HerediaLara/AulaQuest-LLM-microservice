package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Descarga la página {@code watch} de YouTube siguiendo sus redirects a mano:
 * con el UA móvil, {@code www.youtube.com} responde {@code 302} a
 * {@code m.youtube.com}. Revalida cada salto con el guard de SSRF antes de
 * emitirlo y se corta al superar el tope de redirects. */
final class WatchPageFetcher {

  /** Diagnóstico de la cadena de redirects del watch. */
  private static final Logger LOG = LoggerFactory.getLogger(WatchPageFetcher.class);

  /** Cabecera con el destino del redirect que hay que seguir. */
  private static final String LOCATION_HEADER = "Location";

  /** Primer status de error (4xx): su cuerpo no se lee. */
  private static final int HTTP_CLIENT_ERROR_MIN = 400;

  /** Tope por defecto del cuerpo leído de la página watch (la real ronda 1-2 MiB). */
  static final int DEFAULT_MAX_BODY_BYTES = 4 * 1024 * 1024;

  /** Cliente HTTP sin seguir redirects automáticamente. */
  private final RestClient client;

  /** Redirects máximos que se siguen. */
  private final int maxRedirects;

  /** Destinos admitidos en cada salto. */
  private final OutboundUrlGuard.DestinationPolicy policy;

  /** Bytes máximos que se leen del cuerpo final. */
  private final int maxBodyBytes;

  /** Resultado de un salto.
   * @param status status HTTP
   * @param location cabecera Location, o {@code null}
   * @param body cuerpo acotado, o {@code null} si el salto no es el final */
  private record Hop(int status, String location, String body) { }

  /** @param clientParam cliente HTTP sin redirects automáticos
   * @param maxRedirectsParam redirects máximos que se siguen
   * @param policyParam destinos admitidos en cada salto */
  WatchPageFetcher(
      RestClient clientParam, int maxRedirectsParam, OutboundUrlGuard.DestinationPolicy policyParam) {
    this(clientParam, maxRedirectsParam, policyParam, DEFAULT_MAX_BODY_BYTES);
  }

  /** @param clientParam cliente HTTP sin redirects automáticos
   * @param maxRedirectsParam redirects máximos que se siguen
   * @param policyParam destinos admitidos en cada salto
   * @param maxBodyBytesParam bytes máximos que se leen del cuerpo final */
  WatchPageFetcher(
      RestClient clientParam,
      int maxRedirectsParam,
      OutboundUrlGuard.DestinationPolicy policyParam,
      int maxBodyBytesParam) {
    this.maxBodyBytes = Math.max(1, maxBodyBytesParam);
    this.client = clientParam;
    // Un tope negativo dejaría el for sin iterar y el watch sin pedir; se
    // normaliza a 0 (una única petición, sin seguir redirects).
    this.maxRedirects = Math.max(0, maxRedirectsParam);
    this.policy = policyParam;
  }

  /** @param startUrl URL inicial del watch
   * @param userAgent UA móvil de la petición
   * @return el cuerpo final, o {@code null} si un salto no se puede resolver */
  String fetch(String startUrl, String userAgent) {
    String current = startUrl;
    for (int hop = 0; hop <= maxRedirects; hop++) {
      OutboundUrlGuard.requirePublicHttpUrl(current, policy);
      Hop response = hopAt(current, userAgent);
      if (!OutboundUrlGuard.isRedirect(response.status())) {
        return response.body();
      }
      String location = response.location();
      if (location == null || location.isBlank()) {
        LOG.debug("El redirect del watch no trae Location");
        return null;
      }
      current = OutboundUrlGuard.resolveNextHop(current, location);
    }
    LOG.debug("El watch superó el máximo de {} redirects", maxRedirects);
    return null;
  }

  /** Pide un salto y lee su cuerpo acotado solo si es el final y no es un error.
   * @param url destino ya validado
   * @param userAgent UA móvil de la petición
   * @return el salto observado */
  private Hop hopAt(String url, String userAgent) {
    return client
        .get()
        .uri(url)
        .header("User-Agent", userAgent)
        .accept(MediaType.TEXT_HTML)
        .exchange(
            (request, response) -> {
              int status = response.getStatusCode().value();
              String location = response.getHeaders().getFirst(LOCATION_HEADER);
              boolean readable = !OutboundUrlGuard.isRedirect(status) && status < HTTP_CLIENT_ERROR_MIN;
              return new Hop(status, location, readable ? readBounded(response.getBody()) : null);
            });
  }

  /** Lee como mucho {@code maxBodyBytes}: un cuerpo mayor se trunca (la key de
   * la página se busca en el prefijo) en vez de cargarse entero en memoria.
   * @param stream cuerpo crudo
   * @return el prefijo leído como UTF-8
   * @throws IOException si la lectura falla */
  private String readBounded(InputStream stream) throws IOException {
    byte[] read = stream.readNBytes(maxBodyBytes + 1);
    if (read.length > maxBodyBytes) {
      LOG.warn("La página watch superó el tope de {} bytes y se trunca", maxBodyBytes);
      return new String(read, 0, maxBodyBytes, StandardCharsets.UTF_8);
    }
    return new String(read, StandardCharsets.UTF_8);
  }
}
