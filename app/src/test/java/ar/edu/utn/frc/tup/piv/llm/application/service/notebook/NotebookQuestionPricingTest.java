package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.DefaultNotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.DefaultNotebookStudentKeySwitch;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookQuestionPricing.QuestionPrice;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookQuestionPricing.Source;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El precio por pregunta, la key del alumno y lo de la institución leído de
 * la configuración del servicio. */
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
    courseSets(new NotebookCourseExtras(null, null, null, null, 10));

    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(50, Source.INSTITUTION));
  }

  @Test
  void withTheTeacherKeyTheCoursePriceRules() {
    var pricing = new NotebookQuestionPricing(NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 50), true));

    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(0, Source.COURSE));
    courseSets(new NotebookCourseExtras(null, null, null, null, 10));
    assertThat(pricing.priceFor(COURSE)).isEqualTo(new QuestionPrice(10, Source.COURSE));
  }

  @Test
  void theStudentKeyNeedsTheInstitutionAndTheCourse() {
    var allowed = new DefaultNotebookStudentKeySwitch(
        NotebookCourseSettingsFixtures.institution(BOUNDS, true, 0), port);
    var closed = new DefaultNotebookStudentKeySwitch(
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 0), port);

    assertThat(allowed.allows(COURSE)).isTrue();
    assertThat(closed.allows(COURSE)).isFalse();
    courseSets(new NotebookCourseExtras(null, null, null, false, null));
    assertThat(allowed.allows(COURSE)).isFalse();
  }

  @Test
  void theDefaultInstitutionReadsTheServiceConfiguration() {
    var institution = new DefaultNotebookInstitutionPolicy(
        new NotebookSettings(true, true, 10, 20 * NotebookFileLimits.BYTES_PER_MB), BOUNDS, true, 30).current();

    assertThat(institution.enabled()).isTrue();
    assertThat(institution.studentKeyAllowed()).isTrue();
    assertThat(institution.questionPriceCredits()).isEqualTo(30);
    assertThat(institution.reset()).isEqualTo(ResetSchedule.standard(InteractionPeriod.DAILY));
    assertThat(institution.limits().fileCeilings()).isEqualTo(BOUNDS.fileCeilings());
    assertThat(institution.limits().interactionCeilings()).containsEntry(InteractionPeriod.MONTHLY, 3000);
  }
}
