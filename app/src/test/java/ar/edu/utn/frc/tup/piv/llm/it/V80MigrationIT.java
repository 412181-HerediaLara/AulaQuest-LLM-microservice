package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Verifies additive course visibility constraints while preserving old preset rows. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V80MigrationIT extends AbstractIntegrationIT {
  @Test
  void preservesExistingVisibilityAndRequiresCourseOnlyForCoursePresets() {
    UUID publicPreset = UUID.randomUUID();
    UUID privatePreset = UUID.randomUUID();
    UUID coursePreset = UUID.randomUUID();
    UUID author = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    insertPreset(publicPreset, author, "PUBLIC", null);
    insertPreset(privatePreset, author, "PRIVATE", null);
    insertPreset(coursePreset, author, "COURSE", course);

    assertThatThrownBy(() -> insertPreset(UUID.randomUUID(), author, "COURSE", null))
        .isInstanceOf(RuntimeException.class);
    assertThatThrownBy(() -> insertPreset(UUID.randomUUID(), author, "PUBLIC", course))
        .isInstanceOf(RuntimeException.class);
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluation_presets "
        + "where id in (?, ?, ?)", Integer.class, publicPreset, privatePreset, coursePreset))
        .isEqualTo(3);
  }

  private void insertPreset(UUID id, UUID author, String visibility, UUID course) {
    jdbc.update("insert into llm.evaluation_presets (id, title, description, author_user_id, "
        + "author_name, visibility, course_id, rubric_snapshot) "
        + "values (?, 'Title', 'Description', ?, 'Author', ?, ?, '{}'::jsonb)",
        id, author, visibility, course);
  }
}
