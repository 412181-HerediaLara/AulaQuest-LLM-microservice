package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.p4.authz.ServiceEndpointArchitecture;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Every endpoint a service can reach through its scope rule must declare
 * {@code serviceScopes}: with starter 0.2.0 a service is denied wherever the
 * annotation does not name the scopes it may use. The real mappings of every
 * controller are registered without building the application context (no
 * database needed).
 */
class ServiceEndpointArchitectureTest {

  /** Diagnostic probe authorized only by its {@code @PreAuthorize}, never by the starter aspect. */
  private static final Map<String, String> NAMED_EXCEPTIONS = Map.of(
      "diagnostic internal probe guarded by @PreAuthorize only", "GET /api/llm/internal");

  @Test
  void everyServiceReachableEndpointDeclaresItsServiceScopes() throws Exception {
    StaticApplicationContext context = new StaticApplicationContext();
    ControllerMappings mappings = new ControllerMappings();
    mappings.setApplicationContext(context);
    mappings.setEmbeddedValueResolver(ServiceEndpointArchitectureTest::resolvePathProperties);
    mappings.afterPropertiesSet();
    context.getBeanFactory().registerSingleton("requestMappingHandlerMapping", mappings);

    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
    for (BeanDefinition candidate : scanner.findCandidateComponents("ar.edu.utn.frc.tup.piv.llm")) {
      Class<?> type = Class.forName(candidate.getBeanClassName());
      if (type.getProtectionDomain().getCodeSource().getLocation().getPath().contains("test-classes")) {
        continue;
      }
      context.registerBeanDefinition(type.getName(), new RootBeanDefinition(type));
      for (Method method : type.getDeclaredMethods()) {
        if (AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
          RequestMappingInfo info = mappings.mappingFor(method, type);
          if (info != null) {
            mappings.registerMapping(info, type.getName(), method);
          }
        }
      }
    }

    ServiceEndpointArchitecture.assertServiceScopesDeclared(context, NAMED_EXCEPTIONS);
  }

  private static String resolvePathProperties(String value) {
    return value
        .replace("${app.api.private-path}", "/api/llm")
        .replace("${app.api.private-path:/api/llm}", "/api/llm")
        .replace("${app.api.public-path}", "/api/llm/public")
        .replace("${app.api.public-path:/api/llm/public}", "/api/llm/public");
  }

  /** Exposes the protected annotation-to-mapping step. */
  private static final class ControllerMappings extends RequestMappingHandlerMapping {
    RequestMappingInfo mappingFor(Method method, Class<?> type) {
      return getMappingForMethod(method, type);
    }
  }
}
