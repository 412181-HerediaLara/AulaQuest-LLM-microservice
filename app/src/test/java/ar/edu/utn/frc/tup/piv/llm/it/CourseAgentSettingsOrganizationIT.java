package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseAgentSettingsRepository;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** El interruptor del agente es un dato del curso: queda en la organización del dueño y, con
 * multi-org encendido, ninguna otra organización lo lee ni lo pisa. Contra Postgres real (V196). */
class CourseAgentSettingsOrganizationIT extends AbstractIntegrationIT {

  @Autowired
  private CourseAgentSettingsRepository settings;

  @Autowired
  private OrganizationScopeContext organizationScope;

  @AfterEach
  void multiOrgOff() {
    organizationScope.setMultiOrgMode("off");
  }

  private UUID courseOwnedBy(UUID owner) {
    UUID course = UUID.randomUUID();
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)",
        course, owner);
    return course;
  }

  private UUID organizationOf(UUID course) {
    return jdbc.queryForObject(
        "select organization_id from llm.course_agent_settings where course_cohort_id = ?",
        UUID.class, course);
  }

  @Test
  void withMultiOrgOffTheRowTakesTheRegisteredOwnerAndACourseWithoutOwnerStaysUnscoped() {
    UUID owner = UUID.randomUUID();
    UUID owned = courseOwnedBy(owner);
    UUID unowned = UUID.randomUUID();

    settings.save(owned, false, "docente");
    settings.save(unowned, false, "docente");

    assertThat(organizationOf(owned)).isEqualTo(owner);
    assertThat(organizationOf(unowned)).isNull();
    assertThat(settings.setting(owned)).get().extracting(s -> s.enabled()).isEqualTo(false);
    assertThat(settings.setting(unowned)).isPresent();
  }

  @Test
  void withMultiOrgOnTheOwnerReadsAndChangesItsSwitch() {
    UUID owner = UUID.randomUUID();
    UUID course = courseOwnedBy(owner);
    organizationScope.setMultiOrgMode("on");

    try (var ignored = organizationScope.bindOrganization(owner)) {
      settings.save(course, false, "docente");
      assertThat(settings.isEnabled(course)).isFalse();

      settings.save(course, true, "docente");
      assertThat(settings.isEnabled(course)).isTrue();
      assertThat(settings.setting(course)).get().extracting(s -> s.updatedBy()).isEqualTo("docente");
    }
    assertThat(organizationOf(course)).isEqualTo(owner);
  }

  @Test
  void withMultiOrgOnAnotherOrganizationNeitherReadsNorOverwritesTheSwitch() {
    UUID owner = UUID.randomUUID();
    UUID course = courseOwnedBy(owner);
    organizationScope.setMultiOrgMode("on");
    try (var ignored = organizationScope.bindOrganization(owner)) {
      settings.save(course, true, "docente");
    }

    try (var ignored = organizationScope.bindOrganization(UUID.randomUUID())) {
      assertThat(settings.setting(course)).isEmpty();
      assertThat(settings.isEnabled(course)).isFalse();
      // El proxy de @Repository traduce la excepción, así que se mira el mensaje.
      assertThatThrownBy(() -> settings.save(course, false, "intruso"))
          .hasMessageContaining("Organization context is unavailable");
    }

    try (var ignored = organizationScope.bindOrganization(owner)) {
      assertThat(settings.isEnabled(course)).isTrue();
      assertThat(settings.setting(course)).get().extracting(s -> s.updatedBy()).isEqualTo("docente");
    }
  }

  @Test
  void withMultiOrgOnTheSwitchNeedsAnOrganization() {
    organizationScope.setMultiOrgMode("on");
    UUID course = UUID.randomUUID();

    assertThatThrownBy(() -> settings.save(course, false, "docente"))
        .hasMessageContaining("Organization context is unavailable");
    assertThatThrownBy(() -> settings.setting(course))
        .hasMessageContaining("Organization context is unavailable");
  }
}
