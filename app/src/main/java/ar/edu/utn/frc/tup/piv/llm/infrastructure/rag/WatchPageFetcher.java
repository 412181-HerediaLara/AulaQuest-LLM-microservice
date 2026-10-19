package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

  /** Cliente HTTP sin seguir redirects automáticamente. */
  private final RestClient client;

  /** Redirects máximos que se siguen. */
  private final int maxRedirects;

  /** Destinos admitidos en cada salto. */
  private final OutboundUrlGuard.DestinationPolicy policy;

  /** @param clientParam cliente HTTP sin redirects automáticos
   * @param maxRedirectsParam redirects máximos que se siguen
   * @param policyParam destinos admitidos en cada salto */
  WatchPageFetcher(
      RestClient clientParam, int maxRedirectsParam, OutboundUrlGuard.DestinationPolicy policyParam) {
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
      ResponseEntity<String> response =
          client
              .get()
              .uri(current)
              .header("User-Agent", userAgent)
              .accept(MediaType.TEXT_HTML)
              .retrieve()
              .toEntity(String.class);
      if (!OutboundUrlGuard.isRedirect(response.getStatusCode().value())) {
        return response.getBody();
      }
      String location = response.getHeaders().getFirst(LOCATION_HEADER);
      if (location == null || location.isBlank()) {
        LOG.debug("El redirect del watch no trae Location");
        return null;
      }
      current = OutboundUrlGuard.resolveNextHop(current, location);
    }
    LOG.debug("El watch superó el máximo de {} redirects", maxRedirects);
    return null;
  }
}
