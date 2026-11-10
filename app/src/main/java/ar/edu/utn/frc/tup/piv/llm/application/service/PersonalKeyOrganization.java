package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Aislamiento entre organizaciones de las keys personales: una key USER
 * pertenece a una sola organización y solo se activa y se usa en cursos de
 * esa. La organización de un curso es la de {@code course_organizations}; un
 * curso sin fila es de la organización por defecto, la misma que V218 le dio a
 * lo anterior al aislamiento ({@code EXISTING_DATA_ORGANIZATION_ID}). */
@Service
public class PersonalKeyOrganization {
  /** Registro de la organización de cada curso. */
  private final CourseOrganizationQueryPort courses;
  /** Catálogo de keys, para leer la organización de una. */
  private final ProviderCredentialPort credentials;
  /** Organización de los cursos sin fila, o {@code null} si no está definida. */
  private final UUID defaultOrganization;

  /** @param coursesParam registro de la organización de cada curso
   * @param credentialsParam catálogo de keys
   * @param defaultOrganizationParam organización por defecto (la misma variable que usa V218) */
  @Autowired
  public PersonalKeyOrganization(CourseOrganizationQueryPort coursesParam, ProviderCredentialPort credentialsParam,
      @Value("${spring.flyway.placeholders.existing_data_organization_id:}") String defaultOrganizationParam) {
    this.courses = coursesParam;
    this.credentials = credentialsParam;
    this.defaultOrganization = parse(defaultOrganizationParam);
  }

  /** @param course curso
   * @return su organización; la por defecto si el curso no tiene fila */
  public Optional<UUID> organizationOfCourse(UUID course) {
    return courses.find(course).or(() -> Optional.ofNullable(defaultOrganization));
  }

  /** @param credentialId key
   * @param course curso
   * @return si la key existe, tiene organización y es la del curso; una key
   *     sin organización no se admite hasta que se la asigne */
  public boolean credentialInCourseOrganization(UUID credentialId, UUID course) {
    if (credentialId == null || course == null) {
      return false;
    }
    UUID keyOrganization = credentials.get(credentialId)
        .map(ProviderCredentialPort.Credential::organizationId).orElse(null);
    return keyOrganization != null && organizationOfCourse(course).filter(keyOrganization::equals).isPresent();
  }

  private static UUID parse(String value) {
    try {
      return value == null || value.isBlank() ? null : UUID.fromString(value.trim());
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }
}
