package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.UrlExtractionPort;
import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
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

  /** Selectores de ruido que se eliminan antes de extraer texto (CA1). */
  private static final String NOISE_SELECTOR =
      "nav, footer, aside, header, script, style, noscript, form, .ads, .advertisement, .menu";

  /** Etiquetas semánticas de las que se toma el texto principal. */
  private static final String CONTENT_SELECTOR = "h1, h2, h3, p, li";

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
    document.select(NOISE_SELECTOR).remove();

    Element container = selectContainer(document);
    String text = extractText(container);
    if (text.isBlank()) {
      throw new HtmlExtractionException(url, HTTP_OK, new IllegalStateException("Sin texto"));
    }
    return text;
  }

  /** Descarga el documento verificando el status HTTP; un 404/403 o un 5xx se
   * traduce a {@link HtmlExtractionException} con su status para que el
   * clasificador de errores decida si reintentar.
   *
   * <p>Los redirects se siguen a mano en lugar de delegarlos en el cliente: cada
   * salto vuelve a pasar por {@link OutboundUrlGuard}, de modo que un
   * {@code Location} que apunte a loopback, una red privada o la metadata de la
   * nube se rechaza <em>antes</em> de emitir esa petición.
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

  /** Prefiere el contenedor semántico más específico disponible (CA1).
   * @param document DOM ya limpio de ruido
   * @return el contenedor del que extraer texto */
  private Element selectContainer(Document document) {
    Element article = document.selectFirst("article");
    if (article != null) {
      return article;
    }
    Element main = document.selectFirst("main");
    if (main != null) {
      return main;
    }
    return document.body();
  }

  /** Extrae el texto de las etiquetas semánticas del contenedor, o el texto
   * completo si no hay ninguna.
   * @param container contenedor del que extraer
   * @return texto limpio, una línea por etiqueta */
  private String extractText(Element container) {
    if (container == null) {
      return "";
    }
    List<Element> blocks = container.select(CONTENT_SELECTOR);
    String raw =
        blocks.isEmpty()
            ? container.text()
            : blocks.stream().map(Element::text).collect(Collectors.joining("\n\n"));
    return cleanText(raw);
  }

  /** Normaliza el texto extraído para el chunker.
   * @param text texto crudo
   * @return texto sin espacios repetidos ni líneas vacías de más */
  private String cleanText(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("\r\n", "\n")
        .replace("\r", "\n")
        .replaceAll("[\\t\\x0B\\f]+", " ")
        .replaceAll(" +", " ")
        .replaceAll("\n{3,}", "\n\n")
        .replaceAll(" *\\n *", "\n")
        .trim();
  }
}
