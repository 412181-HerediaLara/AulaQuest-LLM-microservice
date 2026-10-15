package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Asegura X-Request-Id en la respuesta (lo genera si falta)
 * y repite traceparent cuando llega.
 */
@Component
public final class RequestTraceFilter extends OncePerRequestFilter {

  /** Cabecera de correlación de la plataforma. */
  public static final String REQUEST_ID_HEADER = "X-Request-Id";
  /** Cabecera W3C Trace Context. */
  public static final String TRACEPARENT_HEADER = "traceparent";

  /** Constructor por defecto gestionado por Spring. */
  protected RequestTraceFilter() {
    super();
  }

  /** {@inheritDoc} */
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId = request.getHeader(REQUEST_ID_HEADER);
    response.setHeader(REQUEST_ID_HEADER,
        StringUtils.hasText(requestId) ? requestId : UUID.randomUUID().toString());
    String traceparent = request.getHeader(TRACEPARENT_HEADER);
    if (StringUtils.hasText(traceparent)) {
      response.setHeader(TRACEPARENT_HEADER, traceparent);
    }
    chain.doFilter(request, response);
  }
}
