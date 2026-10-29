package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Habilita CORS sobre las rutas privadas solo en el perfil `workbench`. */
@Configuration
@Profile("workbench")
public class WorkbenchCorsConfiguration implements WebMvcConfigurer {
  /** Prefijo de las rutas privadas del API, sobre el que se habilita CORS en
   * modo workbench. */
  private final String privatePath;

  /** @param privatePathParam prefijo de rutas privadas del API */
  public WorkbenchCorsConfiguration(
      @org.springframework.beans.factory.annotation.Value("${app.api.private-path}")
          String privatePathParam) {
    this.privatePath = privatePathParam;
  }

  /** Habilita CORS sobre las rutas privadas para los orígenes del Angular local
   * de desarrollo (modo workbench). No hay puntos de extensión pensados para
   * subclases.
   * @param registry registro de mappings CORS de Spring MVC */
  @Override
  public void addCorsMappings(CorsRegistry registry) {
    registry
        .addMapping(privatePath + "/**")
        .allowedOrigins(
            "http://localhost:4200", "http://192.168.0.250:4200", "http://100.68.49.115:4200")
        // Angular's proxy preserves Origin when the workbench is opened from a
        // LAN device.
        // DELETE is required for the logical draft deletion endpoint.
        .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        .allowedHeaders(
            "Content-Type",
            "Idempotency-Key",
            "X-Request-Id",
            "traceparent",
            "X-Workbench-Profile");
  }
}
