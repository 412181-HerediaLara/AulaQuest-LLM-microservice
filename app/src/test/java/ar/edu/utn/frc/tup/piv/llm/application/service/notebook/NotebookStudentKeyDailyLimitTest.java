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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService.TeacherLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Extras;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El tope diario con la key propia lo fija el ADMIN para la organización y el
 * docente, con su key, para el curso, nunca por encima del de la organización. */
class NotebookStudentKeyDailyLimitTest {
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final int INSTITUTION = 50;
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-19T15:00:00Z"), ZoneOffset.UTC);

  private final NotebookCourseSettingsPort courses = mock(NotebookCourseSettingsPort.class);
  private final InteractionUsagePort usage = mock(InteractionUsagePort.class);

  @BeforeEach
  void setUp() {
    when(courses.find(COURSE)).thenReturn(Optional.empty());
    when(courses.save(any(), any(), any())).thenAnswer(call -> new Stored(call.getArgument(1), ACTOR, null));
  }

  private static NotebookInstitutionPolicyPort institution(int daily) {
    var bounds = NotebookInstitutionSettingsServiceTest.courseBounds();
    var policy = new NotebookInstitutionPolicy(new NotebookInstitutionPolicy.Switches(true, true, daily),
        bounds.defaults(), NotebookResetTime.MIDNIGHT, new NotebookInstitutionPolicy.Bounds(bounds.fileCeilings(),
            bounds.interactionCeilings(), bounds.interactionDefaults()));
    return course -> policy;
  }

  private NotebookCourseSettingsService courseService(boolean teacherKey) {
    return NotebookCourseSettingsFixtures.service(courses, institution(INSTITUTION), teacherKey);
  }

  private int ownKeyLimit(boolean teacherKey) {
    var allowance = new NotebookInteractionAllowance(courseService(teacherKey), usage, CLOCK,
        ZoneId.of("America/Argentina/Cordoba"));
    return allowance.usage(COURSE, STUDENT, Lane.STUDENT_KEY).limit();
  }

  private void courseStored(Integer daily) {
    var extras = new NotebookCourseExtras(null, null, null, null, null, daily);
    when(courses.find(COURSE)).thenReturn(Optional.of(new Stored(new NotebookCoursePolicy.Overrides(
        new NotebookFileLimits.Overrides(null, null), NotebookInteractionRule.Overrides.NONE, extras), ACTOR,
        OffsetDateTime.parse("2026-11-19T12:00:00Z"))));
  }

  private static NotebookSettingsPatch patchOf(Field<Integer> daily) {
    return new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.absent(), Field.absent(), daily));
  }

  @Test
  void withoutAnythingInTheCourseTheOwnKeyCeilingIsTheInstitutionOne() {
    assertThat(ownKeyLimit(true)).isEqualTo(INSTITUTION);
    assertThat(courseService(false).view(COURSE).institution().studentKeyDailyLimit()).isEqualTo(INSTITUTION);
  }

  @Test
  void withTheTeacherKeyALowerCourseCeilingRules() {
    courseStored(20);

    assertThat(ownKeyLimit(true)).isEqualTo(20);
  }

  @Test
  void aCourseCeilingAboveTheInstitutionOneNeverRaisesIt() {
    courseStored(90);

    assertThat(ownKeyLimit(true)).isEqualTo(INSTITUTION);
  }

  @Test
  void withTheInstitutionKeyTheCourseCeilingIsIgnored() {
    courseStored(20);

    assertThat(ownKeyLimit(false)).isEqualTo(INSTITUTION);
  }

  @Test
  void theTeacherSetsItAndAnAbsentFieldKeepsItAndNullGoesBackToTheInstitution() {
    var service = courseService(true);

    var set = service.patch(COURSE, patchOf(Field.of(30)), ACTOR);
    assertThat(set.stored().overrides().extras().studentKeyDailyLimit()).isEqualTo(30);
    assertThat(set.effective().rules().studentKeyDailyLimit()).isEqualTo(30);

    courseStored(30);
    var kept = service.patch(COURSE, patchOf(Field.absent()), ACTOR);
    assertThat(kept.stored().overrides().extras().studentKeyDailyLimit()).isEqualTo(30);

    var back = service.patch(COURSE, patchOf(Field.of(null)), ACTOR);
    assertThat(back.stored().overrides().extras().studentKeyDailyLimit()).isNull();
    assertThat(back.effective().rules().studentKeyDailyLimit()).isEqualTo(INSTITUTION);
  }

  @Test
  void theTeacherCannotSetMoreThanTheInstitution() {
    var service = courseService(true);

    assertThatThrownBy(() -> service.patch(COURSE, patchOf(Field.of(INSTITUTION + 1)), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.httpStatus()).isEqualTo(422);
          assertThat(e.errors().getFirst()).containsEntry("field", "student_key_daily_limit")
              .containsEntry("params", Map.of("min", 1, "max", (long) INSTITUTION));
        });
    assertThatThrownBy(() -> service.patch(COURSE, patchOf(Field.of(0)), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.httpStatus()).isEqualTo(422));
    assertThat(service.patch(COURSE, patchOf(Field.of(INSTITUTION)), ACTOR).effective().rules()
        .studentKeyDailyLimit()).isEqualTo(INSTITUTION);
  }

  @Test
  void aStoredCeilingAboveALoweredInstitutionOneDoesNotBlockOtherChanges() {
    // El curso guardó 90 y después el ADMIN bajó el de la organización a 50.
    courseStored(90);
    var service = courseService(true);
    var onlyFiles = new NotebookSettingsPatch(Field.absent(), Field.of(4), Field.absent(), Field.absent(),
        NotebookSettingsPatch.Extras.NONE);

    var saved = service.patch(COURSE, onlyFiles, ACTOR);

    assertThat(saved.stored().overrides().files().maxFiles()).isEqualTo(4);
    assertThat(saved.stored().overrides().extras().studentKeyDailyLimit()).isEqualTo(90);
    assertThat(saved.effective().rules().studentKeyDailyLimit()).isEqualTo(INSTITUTION);
    // Mandarlo de nuevo sí se valida.
    assertThatThrownBy(() -> service.patch(COURSE, patchOf(Field.of(90)), ACTOR))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void theFullReplaceAlsoValidatesTheCeiling() {
    var service = courseService(true);
    var change = new NotebookCourseSettingsService.Change(null, null, null, null,
        new NotebookCourseExtras(null, null, null, null, null, INSTITUTION + 1));

    assertThatThrownBy(() -> service.update(COURSE, change, ACTOR)).isInstanceOf(CodedException.class);
    assertThat(service.update(COURSE, new NotebookCourseSettingsService.Change(null, null, null, null,
        new NotebookCourseExtras(null, null, null, null, null, 10)), ACTOR).effective().rules()
        .studentKeyDailyLimit()).isEqualTo(10);
  }

  @Test
  void withTheInstitutionKeyTheTeacherCannotChangeIt() {
    assertThatThrownBy(() -> courseService(false).patch(COURSE, patchOf(Field.of(10)), ACTOR))
        .isInstanceOf(CodedException.class);
    verify(courses, never()).save(any(), any(), any());
  }

  private final NotebookInstitutionSettingsPort admins = mock(NotebookInstitutionSettingsPort.class);
  private final NotebookInstitutionSettingsService adminService =
      new NotebookInstitutionSettingsService(admins, NotebookInstitutionSettingsServiceTest.serviceDefaults());

  private static Change adminChange(Integer daily) {
    return new Change(new NotebookInstitutionPolicy.Switches(true, true),
        new NotebookInteractionRule(30, InteractionPeriod.DAILY), NotebookResetTime.MIDNIGHT,
        new NotebookFileLimits(20 * MB, 10), new TeacherLimits(new NotebookFileLimits(24 * MB, 50),
            Map.of(InteractionPeriod.DAILY, 100, InteractionPeriod.WEEKLY, 300, InteractionPeriod.MONTHLY, 900)),
        daily);
  }

  private NotebookInstitutionPolicy savedBy(Change change) {
    var captor = ArgumentCaptor.forClass(NotebookInstitutionPolicy.class);
    when(admins.save(eq(ORG), captor.capture(), eq(ACTOR), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call -> new NotebookInstitutionSettingsPort
        .Stored(call.getArgument(1), ACTOR, OffsetDateTime.parse("2026-11-20T12:00:00Z")));
    when(admins.customizedCourses(ORG)).thenReturn(List.of());
    adminService.update(ORG, change, ACTOR);
    return captor.getValue();
  }

  @Test
  void theAdminSetsItUpToAThousand() {
    when(admins.find(ORG)).thenReturn(Optional.empty());

    assertThat(savedBy(adminChange(1000)).switches().studentKeyDailyLimit()).isEqualTo(1000);
    verify(admins).save(eq(ORG), any(), eq(ACTOR), eq(false));
    assertThatThrownBy(() -> adminService.update(ORG, adminChange(1001), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.httpStatus()).isEqualTo(422));
  }

  @Test
  void withoutTheFieldTheAdminKeepsWhatRulesOrTheServiceValue() {
    when(admins.find(ORG)).thenReturn(Optional.empty());
    assertThat(savedBy(adminChange(null)).switches().studentKeyDailyLimit())
        .isEqualTo(NotebookInstitutionPolicy.Switches.DEFAULT_STUDENT_KEY_DAILY_LIMIT);
    // Sin el campo, el upsert conserva el de la fila aunque otro ADMIN lo cambie a la vez.
    verify(admins).save(eq(ORG), any(), eq(ACTOR), eq(true));

    var stored = new NotebookInstitutionSettingsPort.Stored(savedBy(adminChange(120)), ACTOR, null);
    when(admins.find(ORG)).thenReturn(Optional.of(stored));
    assertThat(savedBy(adminChange(null)).switches().studentKeyDailyLimit()).isEqualTo(120);
  }

  @Test
  void theDomainRejectsANonPositiveCeiling() {
    assertThatThrownBy(() -> new NotebookInstitutionPolicy.Switches(true, true, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookCourseExtras(null, null, null, null, null, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new NotebookCourseExtras(null, null, null, null, null, null).ownKeyDailyOn(70)).isEqualTo(70);
  }
}
