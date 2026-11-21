package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.TeacherLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El ADMIN guarda los valores de su organización dentro de los topes técnicos
 * y sus valores nunca pasan los techos que fija para los docentes. */
class NotebookInstitutionSettingsServiceTest {
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();

  static NotebookCourseBounds courseBounds() {
    return new NotebookCourseBounds(new NotebookFileLimits(20 * MB, 10), new NotebookFileLimits(24 * MB, 50),
        Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800),
        Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
  }

  static NotebookInstitutionDefaults serviceDefaults() {
    return new NotebookInstitutionDefaults(courseBounds(), false, 0);
  }

  private final NotebookInstitutionSettingsPort port = mock(NotebookInstitutionSettingsPort.class);
  private final NotebookInstitutionSettingsService service =
      new NotebookInstitutionSettingsService(port, serviceDefaults());

  private static Map<InteractionPeriod, Integer> ceilings(int daily, int weekly, int monthly) {
    var values = new EnumMap<InteractionPeriod, Integer>(InteractionPeriod.class);
    values.put(InteractionPeriod.DAILY, daily);
    values.put(InteractionPeriod.WEEKLY, weekly);
    values.put(InteractionPeriod.MONTHLY, monthly);
    return values;
  }

  private static Change change(int limit, NotebookFileLimits files, long price, TeacherLimits teacher) {
    return new Change(new NotebookInstitutionPolicy.Switches(true, true),
        new NotebookInteractionRule(limit, InteractionPeriod.WEEKLY), new NotebookResetTime(3, 8, 30), files, price,
        teacher);
  }

  private static TeacherLimits teacher() {
    return new TeacherLimits(new NotebookFileLimits(24 * MB, 50), ceilings(100, 300, 900));
  }

  @Test
  void withoutARowItShowsTheServiceValues() {
    when(port.find(ORG)).thenReturn(Optional.empty());
    when(port.customizedCourses(ORG)).thenReturn(List.of(COURSE));

    var view = service.view(ORG);

    assertThat(view.stored()).isNull();
    assertThat(view.current()).isEqualTo(view.serviceDefaults());
    assertThat(view.current().switches().notebookEnabled()).isTrue();
    assertThat(view.current().reset()).isEqualTo(NotebookResetTime.MIDNIGHT);
    assertThat(view.technical().maxFileBytes()).isEqualTo(24 * MB);
    assertThat(view.customizedCourses()).containsExactly(COURSE);
  }

  @Test
  void itSavesTheWholePolicyWithDefaultsForTheOtherPeriods() {
    var captor = ArgumentCaptor.forClass(NotebookInstitutionPolicy.class);
    when(port.save(eq(ORG), captor.capture(), eq(ADMIN))).thenAnswer(call ->
        new Stored(call.getArgument(1), ADMIN, OffsetDateTime.parse("2026-11-20T12:00:00Z")));
    when(port.customizedCourses(ORG)).thenReturn(List.of());

    var view = service.update(ORG, change(250, new NotebookFileLimits(20 * MB, 10), 50, teacher()), ADMIN);

    var saved = captor.getValue();
    assertThat(saved.questionPriceCredits()).isEqualTo(50);
    assertThat(saved.reset()).isEqualTo(new NotebookResetTime(3, 8, 30));
    // El período elegido toma el valor del ADMIN; los otros, el del servicio sin pasar el techo.
    assertThat(saved.bounds().interactionDefaults()).containsEntry(InteractionPeriod.WEEKLY, 250)
        .containsEntry(InteractionPeriod.DAILY, 40).containsEntry(InteractionPeriod.MONTHLY, 800);
    assertThat(view.stored().updatedBy()).isEqualTo(ADMIN);
    assertThat(view.current()).isEqualTo(saved);
  }

  @Test
  void aServiceDefaultAboveTheNewCeilingIsCapped() {
    var captor = ArgumentCaptor.forClass(NotebookInstitutionPolicy.class);
    when(port.save(eq(ORG), captor.capture(), eq(ADMIN))).thenAnswer(call ->
        new Stored(call.getArgument(1), ADMIN, OffsetDateTime.now()));
    var low = new TeacherLimits(new NotebookFileLimits(24 * MB, 50), ceilings(10, 300, 500));

    service.update(ORG, change(100, new NotebookFileLimits(MB, 1), 0, low), ADMIN);

    assertThat(captor.getValue().bounds().interactionDefaults()).containsEntry(InteractionPeriod.DAILY, 10)
        .containsEntry(InteractionPeriod.MONTHLY, 500);
  }

  @Test
  void valuesAboveTheTeacherCeilingsAre422WithTheField() {
    assertField(change(301, new NotebookFileLimits(MB, 1), 0, teacher()), "questions.limit");
    assertField(change(1, new NotebookFileLimits(MB, 51), 0, teacher()), "files.max_files");
    assertField(change(1, new NotebookFileLimits(25 * MB, 1), 0, teacher()), "files.max_file_mb");
  }

  @Test
  void ceilingsAndPriceAboveTheTechnicalLimitsAre422() {
    var files = new NotebookFileLimits(MB, 1);
    assertField(change(1, files, 1_000_001, teacher()), "price_credits");
    assertField(change(1, files, 0, new TeacherLimits(new NotebookFileLimits(25 * MB, 50), ceilings(1, 1, 1))),
        "teacher_limits.max_file_mb");
    assertField(change(1, files, 0, new TeacherLimits(new NotebookFileLimits(MB, 501), ceilings(1, 1, 1))),
        "teacher_limits.max_files");
    assertField(change(1, files, 0, new TeacherLimits(new NotebookFileLimits(MB, 1), ceilings(1, 100_001, 1))),
        "teacher_limits.questions.weekly");
  }

  private void assertField(Change change, String field) {
    assertThatThrownBy(() -> service.update(ORG, change, ADMIN))
        .isInstanceOfSatisfying(CodedException.class, error -> assertThat(error.getMessage()).contains(field));
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void thePriceComesFromTheInstitutionOfTheCourse() {
    var institution = mock(NotebookInstitutionPolicyPort.class);
    var policy = serviceDefaults().fallback();
    when(institution.forCourse(COURSE)).thenReturn(new NotebookInstitutionPolicy(policy.switches(),
        policy.defaults(), policy.reset(), policy.bounds(), 75));

    var coursePort = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.class);
    when(coursePort.find(COURSE)).thenReturn(java.util.Optional.empty());
    var price = new NotebookQuestionPricing(NotebookCourseSettingsFixtures.service(coursePort, institution, false))
        .priceFor(COURSE);

    assertThat(price.credits()).isEqualTo(75);
    assertThat(price.source()).isEqualTo(NotebookQuestionPricing.Source.INSTITUTION);
    assertThat(price.free()).isFalse();
    assertThat(new NotebookQuestionPricing.QuestionPrice(0, NotebookQuestionPricing.Source.COURSE).free()).isTrue();
  }
}
