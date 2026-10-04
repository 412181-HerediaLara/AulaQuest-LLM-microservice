package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Exige el scope M2M antes de leer y validar el body: sin identidad responde
 * 401 y no 400 con el detalle de validación (contrato 1.2.0). */
@Configuration
public class ModerationAuthorizationConfiguration implements WebMvcConfigurer {

  /** Validador de scope M2M. */
  private final ObjectProvider<ModerationGatewayAuthorization> authorization;
  /** Prefijo de las rutas privadas del API. */
  private final String privatePath;

  /** @param authorizationParam validador de scope M2M (opcional)
   * @param privatePathParam prefijo de rutas privadas del API */
  public ModerationAuthorizationConfiguration(
      ObjectProvider<ModerationGatewayAuthorization> authorizationParam,
      @Value("${app.api.private-path:/api/llm}") String privatePathParam) {
    this.authorization = authorizationParam;
    this.privatePath = privatePathParam;
  }

  /** No pensado para extensión.
   * @param registry registro de interceptores de Spring MVC */
  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    authorization.ifAvailable(
        scope ->
            registry
                .addInterceptor(new ScopeInterceptor(scope))
                .addPathPatterns(privatePath + "/moderation/v1/decisions/**"));
  }

  /** Corre antes de resolver y validar los argumentos del controlador. */
  public static final class ScopeInterceptor implements HandlerInterceptor {

    /** Validador de scope M2M. */
    private final ModerationGatewayAuthorization authorization;

    /** @param authorizationParam validador de scope M2M */
    public ScopeInterceptor(ModerationGatewayAuthorization authorizationParam) {
      this.authorization = authorizationParam;
    }

    /** @param request petición entrante
     * @param response respuesta
     * @param handler controlador destino
     * @return true si el scope es válido; si no, lanza 401 */
    @Override
    public boolean preHandle(
        HttpServletRequest request, HttpServletResponse response, Object handler) {
      authorization.requireScope();
      return true;
    }
  }
}
