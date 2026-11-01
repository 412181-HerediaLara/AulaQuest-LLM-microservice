package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import jakarta.servlet.Filter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/** Supplies the default test organization for integration requests to course-scoped routes. */
@TestConfiguration(proxyBeanMethods = false)
class TestCourseOwnershipConfiguration {

  /**
   * MockMvc atiende el request en el hilo del test, que tiene fijada la organización por defecto.
   * En producción ese hilo no tiene ninguna, así que se oculta durante el request: la organización
   * sale de los headers y del gate del curso, como en el servicio real.
   * @param scope contexto de organización
   * @return filtro que oculta la organización del hilo del test
   */
  @Bean
  @Order(Ordered.HIGHEST_PRECEDENCE)
  Filter hideTestThreadOrganizationFromRequests(OrganizationScopeContext scope) {
    return (request, response, chain) -> {
      try (var ignored = scope.bindRequest(null, null)) {
        chain.doFilter(request, response);
      }
    };
  }

  @Bean
  @Primary
  CourseOwnershipPort testCourseOwnership() {
    return (courseId, organizationId) ->
        TestOrganization.ID.equals(organizationId)
            ? CourseOwnershipPort.Ownership.OWNED
            : CourseOwnershipPort.Ownership.NOT_OWNED;
  }
}
