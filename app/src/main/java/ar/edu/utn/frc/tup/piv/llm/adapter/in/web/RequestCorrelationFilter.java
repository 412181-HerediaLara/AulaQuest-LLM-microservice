package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Filtro de correlación transversal (CA2 / H03·T7). Garantiza que toda
 * respuesta (éxito o error) devuelva la cabecera X-Request-Id: preservando la
 * recibida o generando un UUID si no fue provista. Además, si se recibe
 * traceparent (W3C Trace Context), inyecta el traceId en el MDC. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestCorrelationFilter extends OncePerRequestFilter {
  /** Cabecera de correlación aplicada por esta instancia. */
  private final String requestIdHeader;

  /** Logger de la clase. */
  private static final org.slf4j.Logger LOG =
      org.slf4j.LoggerFactory.getLogger(RequestCorrelationFilter.class);

  /** Cabecera HTTP de correlación de request. */
  public static final String REQUEST_ID_HEADER = "X-Request-Id";

  /** Clave del MDC bajo la que se publica el request id para el logging. */
  public static final String REQUEST_ID_MDC_KEY = "requestId";

  /** Cabecera W3C Trace Context recibida del llamador. */
  public static final String TRACEPARENT_HEADER = "traceparent";

  /** Clave del MDC bajo la que se publica el trace id para el logging. */
  public static final String TRACE_ID_MDC_KEY = "traceId";

  /** Clave del MDC bajo la que se publica el span id (parent-id W3C) para el
   * logging (HU #4008, #4012). */
  public static final String SPAN_ID_MDC_KEY = "spanId";

  /** Factor de conversión nanosegundos a milisegundos, para medir la duración
   * del request. */
  private static final long NANOS_PER_MILLI = 1_000_000;

  /** Cantidad de segmentos de un {@code traceparent} bien formado. */
  private static final int TRACEPARENT_PARTS = 4;

  /** Crea el filtro con la cabecera de correlación predeterminada. */
  public RequestCorrelationFilter() {
    this.requestIdHeader = REQUEST_ID_HEADER;
  }

  /** Asegura el request id de respuesta y publica request id/trace id.
   * @param request petición entrante.
   * @param response respuesta en curso.
   * @param filterChain resto de la cadena de filtros a ejecutar.
   * @throws ServletException si falla el resto de la cadena de filtros.
   * @throws IOException si falla el resto de la cadena de filtros. */
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    long inicio = System.nanoTime();
    String requestId = request.getHeader(requestIdHeader);
    if (!TraceContext.isValidRequestId(requestId)) {
      requestId = UUID.randomUUID().toString();
    }
    response.setHeader(requestIdHeader, requestId);
    request.setAttribute(requestIdHeader, requestId);
    MDC.put(REQUEST_ID_MDC_KEY, requestId);

    String traceparent = request.getHeader(TRACEPARENT_HEADER);
    boolean traceIdSet = false;
    boolean spanIdSet = false;
    if (traceparent != null && !traceparent.isBlank()) {
      String traceId = extractTraceId(traceparent);
      MDC.put(TRACE_ID_MDC_KEY, traceId);
      traceIdSet = true;
      String spanId = extractSpanId(traceparent);
      if (spanId != null) {
        MDC.put(SPAN_ID_MDC_KEY, spanId);
        spanIdSet = true;
      }
    }
    // El traceparent W3C válido es el padre de los eventos que encole
    // esta request (KafkaEventProducer deriva de él el del mensaje).
    boolean traceparentSet = TraceContext.isValidTraceparent(traceparent);
    if (traceparentSet) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, traceparent);
    }

    try {
      filterChain.doFilter(request, response);
    } finally {
      LOG.info(
          "{} {} -> {} ({} ms)",
          request.getMethod(),
          request.getRequestURI(),
          response.getStatus(),
          (System.nanoTime() - inicio) / NANOS_PER_MILLI);
      MDC.remove(REQUEST_ID_MDC_KEY);
      if (traceIdSet) {
        MDC.remove(TRACE_ID_MDC_KEY);
      }
      if (spanIdSet) {
        MDC.remove(SPAN_ID_MDC_KEY);
      }
      if (traceparentSet) {
        MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
      }
    }
  }

  private String extractTraceId(String traceparent) {
    String[] parts = traceparent.split("-");
    if (parts.length >= TRACEPARENT_PARTS && parts[0].length() == 2) {
      return parts[1];
    }
    return traceparent;
  }

  private String extractSpanId(String traceparent) {
    String[] parts = traceparent.split("-");
    if (parts.length >= TRACEPARENT_PARTS && parts[0].length() == 2) {
      return parts[2];
    }
    return null;
  }
}
