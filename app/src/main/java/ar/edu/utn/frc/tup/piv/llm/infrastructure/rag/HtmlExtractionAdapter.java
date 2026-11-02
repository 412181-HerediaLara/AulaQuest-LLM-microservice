package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Adaptador de {@link UrlExtractionPort} (HU 4477, T4481): descarga el HTML de
 * una URL con un tope de tiempo TOTAL y extrae solo el contenido principal con
 * Jsoup, descartando menús, publicidad y pie de página. Profundidad 0: nunca
 * sigue enlaces hacia otras páginas (CA1). */
@Component
public class HtmlExtractionAdapter implements UrlExtractionPort {

  /** Cuántos timeouts de red como máximo dura toda la cadena de redirects y lecturas. */
  private static final int TOTAL_BUDGET_FACTOR = 3;

  /** Único status aceptado como éxito para una página enlazada. */
  private static final int HTTP_OK = 200;

  /** Status usado para señalar una URL con esquema no soportado (error permanente). */
  private static final int HTTP_BAD_REQUEST = 400;

  /** Marca del charset dentro del Content-Type. */
  private static final String CHARSET_PARAM = "charset=";

  /** Timeout aplicado a la descarga de la URL. */
  private final int timeoutMs;

  /** Destinos admitidos al descargar. En producción siempre pública. */
  private final OutboundUrlGuard.DestinationPolicy destinationPolicy;

  /** Transporte acotado en bytes y tiempo. */
  private final BoundedPageFetcher fetcher;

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
    this.destinationPolicy = destinationPolicyParam;
    this.fetcher = new BoundedPageFetcher(timeoutMsParam, maxBodyBytesParam);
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

  /** Descarga el documento siguiendo los redirects a mano: cada salto se
   * revalida con {@link OutboundUrlGuard} y todo el recorrido comparte un plazo.
   * @param url URL a descargar
   * @return el DOM de la página */
  private Document fetch(String url) {
    String current = url;
    long deadlineNanos =
        System.nanoTime() + TimeUnit.MILLISECONDS.toNanos((long) timeoutMs * TOTAL_BUDGET_FACTOR);
    for (int hop = 0; hop <= OutboundUrlGuard.MAX_REDIRECTS; hop++) {
      requirePublicUrl(current);
      BoundedPageFetcher.Page page = fetcher.get(current, remainingMillis(current, deadlineNanos));
      if (page.status() == HTTP_OK) {
        return parseBody(page, current);
      }
      if (!OutboundUrlGuard.isRedirect(page.status())) {
        throw new HtmlExtractionException(current, page.status());
      }
      current = nextHop(current, page.location());
    }
    throw new HtmlExtractionException(
        url, HTTP_BAD_REQUEST, new IllegalStateException("Se superó el máximo de redirects"));
  }

  /** @param url URL en curso, para el mensaje de error
   * @param deadlineNanos instante límite de toda la cadena
   * @return milisegundos de red que aún se pueden gastar
   * @throws HtmlExtractionException (status 0, transitorio) si el plazo se agotó */
  private int remainingMillis(String url, long deadlineNanos) {
    long remaining = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
    if (remaining <= 0) {
      throw new HtmlExtractionException(
          url, 0, new IllegalStateException("Se agotó el tiempo total de descarga"));
    }
    return (int) remaining;
  }

  /** @param current URL que originó el redirect
   * @param location cabecera Location, aún sin validar
   * @return URL del siguiente salto, aún sin validar */
  private String nextHop(String current, String location) {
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

  /** @param page respuesta 200 con su cuerpo
   * @param url URL de la página
   * @return el DOM; un tipo que no es texto/XML falla como antes lo hacía Jsoup */
  private Document parseBody(BoundedPageFetcher.Page page, String url) {
    String type = page.contentType() == null ? "" : page.contentType().toLowerCase(Locale.ROOT);
    if (!type.isEmpty() && !type.startsWith("text/") && !type.contains("xml")) {
      throw new HtmlExtractionException(
          url, HTTP_OK, new IllegalStateException("Tipo de contenido no soportado: " + type));
    }
    try {
      return Jsoup.parse(new ByteArrayInputStream(page.body()), charsetOf(type), url);
    } catch (IOException parseFailure) {
      throw new HtmlExtractionException(url, HTTP_OK, parseFailure);
    }
  }

  /** @param contentType Content-Type en minúsculas
   * @return el charset declarado, o {@code null} para que Jsoup lo detecte */
  private static String charsetOf(String contentType) {
    int index = contentType.indexOf(CHARSET_PARAM);
    if (index < 0) {
      return null;
    }
    String value = contentType.substring(index + CHARSET_PARAM.length());
    int end = value.indexOf(';');
    return (end < 0 ? value : value.substring(0, end)).replace("\"", "").trim();
  }

  /** Exige una URL pública: un destino no público es error permanente (400).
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
