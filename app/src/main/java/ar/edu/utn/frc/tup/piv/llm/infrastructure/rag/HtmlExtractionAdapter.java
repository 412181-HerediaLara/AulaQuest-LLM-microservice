package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import java.io.IOException;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Adaptador Jsoup de {@link UrlExtractionPort} (HU 4477, T4481): descarga el
 * DOM de una URL con timeout estricto y extrae solo el contenido principal,
 * descartando menús, publicidad y pie de página. Profundidad 0: nunca sigue
 * enlaces hacia otras páginas (CA1). */
@Component
public class HtmlExtractionAdapter implements UrlExtractionPort {

  /** Único status aceptado como éxito para una página enlazada. */
  private static final int HTTP_OK = 200;

  /** Status usado para señalar una URL con esquema no soportado (error permanente). */
  private static final int HTTP_BAD_REQUEST = 400;

  /** Header con la location del siguiente salto. */
  private static final String LOCATION_HEADER = "Location";

  /** User-Agent usado en la petición externa. */
  private static final String USER_AGENT = "llm-service-rag/1.0";

  /** Timeout aplicado a la descarga de la URL. */
  private final int timeoutMs;

  /** Tope de bytes aceptado para el cuerpo descargado (evita OOM). */
  private final int maxBodyBytes;

  /** Destinos admitidos al descargar. En producción siempre pública. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado */
  @Autowired
  public HtmlExtractionAdapter(
      @Value("${llm.rag.extraction-timeout-ms:10000}") int timeoutMsParam,
      @Value("${llm.rag.max-upload-bytes:26214400}") int maxBodyBytesParam) {
    this(timeoutMsParam, maxBodyBytesParam, OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
  }

  /** Visible para tests: el servidor de pruebas escucha en loopback.
   * @param timeoutMsParam timeout de red en milisegundos
   * @param maxBodyBytesParam tope de bytes del cuerpo descargado
   * @param destinationPolicyParam destinos admitidos */
  HtmlExtractionAdapter(
      int timeoutMsParam,
      int maxBodyBytesParam,
      OutboundUrlGuard.DestinationPolicy destinationPolicyParam) {
    this.timeoutMs = timeoutMsParam;
    this.maxBodyBytes = maxBodyBytesParam;
    this.destinationPolicy = destinationPolicyParam;
  }

  /** @param url URL pública a extraer
   * @return el texto principal limpio de la página
   * @throws HtmlExtractionException si la descarga falla, el status no es 200
   *     o no hay texto indexable */
  @Override
  public String extractMainText(String url) {
    Document document = fetch(url);
    String text;
    try {
      text = HtmlTextExtractor.mainText(document);
    } catch (HtmlNestingTooDeepException tooDeep) {
      throw new HtmlExtractionException(url, HTTP_BAD_REQUEST, tooDeep);
    }
    if (text.isBlank()) {
      throw new HtmlExtractionException(url, HTTP_OK, new IllegalStateException("Sin texto"));
    }
    return text;
  }

  /** Descarga el documento; un 4xx o 5xx se traduce a
   * {@link HtmlExtractionException} con su status. Los redirects se siguen a
   * mano y cada salto se revalida con {@link OutboundUrlGuard}.
   *
   * @param url URL a descargar
   * @return el DOM de la página */
  private Document fetch(String url) {
    String current = url;
    for (int hop = 0; hop <= OutboundUrlGuard.MAX_REDIRECTS; hop++) {
      requirePublicUrl(current);
      Connection.Response response = requestOnce(current);
      if (response.statusCode() == HTTP_OK) {
        return parseBody(response, current);
      }
      if (!OutboundUrlGuard.isRedirect(response.statusCode())) {
        throw new HtmlExtractionException(current, response.statusCode());
      }
      current = nextHop(current, response);
    }
    throw new HtmlExtractionException(
        url, HTTP_BAD_REQUEST, new IllegalStateException("Se superó el máximo de redirects"));
  }

  /** Emite una sola petición, sin seguir redirects.
   * @param url destino ya validado
   * @return la respuesta cruda del origen */
  private Connection.Response requestOnce(String url) {
    try {
      return Jsoup.connect(url)
          .userAgent(USER_AGENT)
          .timeout(timeoutMs)
          .maxBodySize(maxBodyBytes)
          .ignoreHttpErrors(true)
          .followRedirects(false)
          .execute();
    } catch (IOException networkFailure) {
      // Timeout, DNS o conexión rechazada: status 0 para que el clasificador lo
      // trate como transitorio.
      throw new HtmlExtractionException(url, 0, networkFailure);
    }
  }

  /** @param response respuesta 3xx
   * @param current URL que la originó
   * @return URL del siguiente salto, aún sin validar */
  private String nextHop(String current, Connection.Response response) {
    String location = response.header(LOCATION_HEADER);
    if (location == null || location.isBlank()) {
      throw new HtmlExtractionException(
          current, HTTP_BAD_REQUEST, new IllegalStateException("Redirección sin Location"));
    }
    try {
      return OutboundUrlGuard.resolveNextHop(current, location);
    } catch (IllegalArgumentException rejectedLocation) {
      throw new HtmlExtractionException(current, HTTP_BAD_REQUEST, rejectedLocation);
    }
  }

  private Document parseBody(Connection.Response response, String url) {
    try {
      return response.parse();
    } catch (IOException parseFailure) {
      throw new HtmlExtractionException(url, HTTP_OK, parseFailure);
    }
  }

  /** Exige una URL pública: descarta `file:`, `ftp:` y destinos internos
   * (loopback, redes privadas, link-local). Un destino no público es error
   * permanente (400), no se reintenta.
   * @param url URL a validar
   * @return la URL normalizada */
  private String requirePublicUrl(String url) {
    try {
      return OutboundUrlGuard.requirePublicHttpUrl(url, destinationPolicy).toString();
    } catch (IllegalArgumentException rejectedUrl) {
      throw new HtmlExtractionException(url, HTTP_BAD_REQUEST, rejectedUrl);
    }
  }

}
