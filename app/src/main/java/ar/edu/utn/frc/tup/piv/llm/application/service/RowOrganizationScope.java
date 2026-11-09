package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Fija, mientras un worker procesa una fila, la organización dueña de esa
 * fila (M4): la que la fila guarda o, si no la guarda, la del curso según
 * {@code course_organizations}. Sin ninguna de las dos se rechaza: el worker
 * nunca elige modelo, key, tope ni fondos sin saber de qué organización son. */
@Component
public class RowOrganizationScope {
  /** Contexto donde se fija la organización. */
  private final OrganizationScopeContext organizations;
  /** Dueño de cada curso. */
  private final CourseOrganizationQueryPort courses;

  /** @param organizationsParam contexto de organización
   * @param coursesParam dueño de cada curso */
  public RowOrganizationScope(OrganizationScopeContext organizationsParam, CourseOrganizationQueryPort coursesParam) {
    this.organizations = organizationsParam;
    this.courses = coursesParam;
  }

  /** @param rowOrganization organización guardada en la fila, o {@code null}
   * @param course curso de la fila, o {@code null}
   * @param work trabajo a correr con la organización fijada
   * @param <T> resultado del trabajo
   * @return lo que devuelve el trabajo; sin organización, el 404 genérico */
  public <T> T call(UUID rowOrganization, UUID course, Supplier<T> work) {
    try (var ignored = organizations.bindOrganization(organizationOf(rowOrganization, course).orElse(null))) {
      return work.get();
    }
  }

  /** @param rowOrganization organización guardada en la fila, o {@code null}
   * @param course curso de la fila, o {@code null}
   * @return la organización dueña, o vacío si no se conoce */
  public java.util.Optional<UUID> organizationOf(UUID rowOrganization, UUID course) {
    if (rowOrganization != null) {
      return java.util.Optional.of(rowOrganization);
    }
    return course == null ? java.util.Optional.empty() : courses.find(course);
  }

  /** @param course curso de la fila
   * @param work trabajo a correr con la organización del curso fijada
   * @throws OrganizationScopeContext.OrganizationScopeUnavailableException
   *     si el curso no tiene dueño */
  public void run(UUID course, Runnable work) {
    call(null, course, () -> {
      work.run();
      return null;
    });
  }
}
