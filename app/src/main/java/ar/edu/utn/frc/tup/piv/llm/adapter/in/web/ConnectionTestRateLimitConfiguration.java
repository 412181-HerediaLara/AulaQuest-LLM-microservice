package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.ConnectionTestRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// Un solo punto para las tres rutas de "Probar conexión" con key nueva (global,
// del curso y mis keys), en lugar de repetir el tope en cada una. Son las que
// pueden usarse para golpear a un proveedor o probar keys ajenas; las de una
// credencial guardada ({id}/connection-test) no cuentan: las cubre el caché por
// credencial de ConnectionTestResults.
/** Aplica el tope de "Probar conexión" con key nueva antes de llegar al controller. */
@Configuration
public class ConnectionTestRateLimitConfiguration implements WebMvcConfigurer {
  // Se compara contra el patrón que resolvió Spring, no contra la URI cruda:
  // una URI con %2D o parámetros de ruta llega al mismo handler sin terminar
  // en este sufijo.
  /** Sufijo del patrón de la prueba con key nueva (sin id de credencial). */
  private static final String NEW_KEY_TEST = "/provider-credentials/connection-test";

  /** Tope por usuario; ausente en los tests de controllers (@WebMvcTest). */
  private final ObjectProvider<ConnectionTestRateLimiter> limiters;

  /** @param limitersParam tope por usuario, si está en el contexto */
  public ConnectionTestRateLimitConfiguration(ObjectProvider<ConnectionTestRateLimiter> limitersParam) {
    this.limiters = limitersParam;
  }

  /** @param registry interceptores de Spring MVC */
  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    ConnectionTestRateLimiter limiter = limiters.getIfAvailable();
    if (limiter == null) {
      return;
    }
    registry.addInterceptor(new HandlerInterceptor() {
      @Override
      public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if ("POST".equals(request.getMethod())
            && pattern instanceof String matched && matched.endsWith(NEW_KEY_TEST)) {
          Authentication auth = SecurityContextHolder.getContext().getAuthentication();
          // Sin identidad no hay a quién contarle: el controller lo
          // rechaza igual.
          if (auth != null) {
            limiter.acquire(auth.getName());
          }
        }
        return true;
      }
    });
  }
}
