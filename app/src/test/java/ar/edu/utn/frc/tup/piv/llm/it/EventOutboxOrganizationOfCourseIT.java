package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** La organización de un evento del outbox sale del dueño registrado del curso, contra Postgres real. */
class EventOutboxOrganizationOfCourseIT extends AbstractIntegrationIT {

  @Autowired
  private EventOutboxRepository outbox;

  @Autowired
  private OrganizationScopeContext organizationScope;

  @Test
  void aRegisteredCourseGivesItsOwnerAndAnUnknownCourseNoneWithMultiOrgOff() {
    UUID course = UUID.randomUUID();
    UUID owner = UUID.randomUUID();
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        course, owner);

    assertThat(outbox.organizationOfCourse(course)).isEqualTo(owner);
    // El id llega como texto en mayúsculas desde algunos payloads: sigue siendo el mismo curso.
    assertThat(outbox.organizationOfCourse(course.toString().toUpperCase(java.util.Locale.ROOT)))
        .isEqualTo(owner);
    // Con multi-org apagado, un curso sin dueño registrado publica sin organización.
    assertThat(outbox.organizationOfCourse(UUID.randomUUID())).isNull();
    assertThat(outbox.organizationOfCourse("curso-sin-uuid")).isNull();
  }

  @Test
  void withMultiOrgOnAnUnknownOrNonUuidCourseHasNoOrganization() {
    organizationScope.setMultiOrgMode("on");
    try {
      // Sin organización por defecto: un curso sin dueño registrado no publica eventos.
      // El proxy de @Repository traduce la excepción, así que se mira el mensaje.
      assertThatThrownBy(() -> outbox.organizationOfCourse(UUID.randomUUID()))
          .hasMessageContaining("no owning organization");
      assertThatThrownBy(() -> outbox.organizationOfCourse("curso-sin-uuid"))
          .hasMessageContaining("no owning organization");
    } finally {
      organizationScope.setMultiOrgMode("off");
    }
  }
}
