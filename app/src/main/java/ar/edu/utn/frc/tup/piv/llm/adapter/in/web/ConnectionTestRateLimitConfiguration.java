package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.service.ConnectionTestRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

// Un solo punto para las seis rutas de "Probar conexión" (global, del curso y
// mis keys, con y sin key guardada), en lugar de repetir el tope en cada una.
/** Aplica el tope de "Probar conexión" antes de llegar al controller. */
@Configuration
public class ConnectionTestRateLimitConfiguration implements WebMvcConfigurer {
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
        if ("POST".equals(request.getMethod()) && request.getRequestURI().endsWith("/connection-test")) {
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
