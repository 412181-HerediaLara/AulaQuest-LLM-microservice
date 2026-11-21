package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.DefaultNotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookQuestionPricing.QuestionPrice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookQuestionPricing.Source;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El precio por pregunta y la key del alumno según la key del curso. */
class NotebookQuestionPricingTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final NotebookCourseBounds BOUNDS = new NotebookCourseBounds(
      new NotebookSettings(true, true, 10, 20 * NotebookFileLimits.BYTES_PER_MB), 10,
      24 * NotebookFileLimits.BYTES_PER_MB, 50, "DAILY=40,WEEKLY=200,MONTHLY=800", "DAILY=200,WEEKLY=1000,MONTHLY=3000");

  private final NotebookCourseSettingsPort port = mock(NotebookCourseSettingsPort.class);

  @BeforeEach
  void setUp() {
    when(port.find(any())).thenReturn(Optional.empty());
  }

  private void courseSets(NotebookCourseExtras extras) {
    var overrides = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, null),
        NotebookInteractionRule.Overrides.NONE, extras);
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(overrides, UUID.randomUUID(), null)));
  }

  @Test
  void withTheInstitutionKeyTheInstitutionPriceRules() {
    var pricing = new NotebookQuestionPricing(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 50), false));
    courseSets(new NotebookCourseExtras(null, null, null, null, null, 10L));

    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(50, Source.INSTITUTION));
    assertThat(pricing.priceFor(COURSE).free()).isFalse();
  }

  @Test
  void withTheTeacherKeyTheCoursePriceRulesStartingFromTheInstitutionOne() {
    var pricing = new NotebookQuestionPricing(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 50), true));

    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(50, Source.COURSE));
    courseSets(new NotebookCourseExtras(null, null, null, null, null, 0L));
    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(0, Source.COURSE));
    assertThat(pricing.priceFor(COURSE).free()).isTrue();
  }

  @Test
  void theStudentKeyNeedsTheInstitutionAndWithTheTeacherKeyTheCourse() {
    var allowed = new DefaultNotebookStudentKeySwitch(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, true, 0), true));
    var closed = new DefaultNotebookStudentKeySwitch(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 0), true));
    var institutionKey = new DefaultNotebookStudentKeySwitch(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, true, 0), false));

    assertThat(allowed.allows(COURSE)).isTrue();
    assertThat(closed.allows(COURSE)).isFalse();
    courseSets(new NotebookCourseExtras(null, null, null, null, false, null));
    assertThat(allowed.allows(COURSE)).isFalse();
    assertThat(institutionKey.allows(COURSE)).isTrue();
  }
}
