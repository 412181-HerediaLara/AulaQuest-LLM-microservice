package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookCourseSettings;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy.Overrides;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Topes de archivos del cuaderno por curso con Postgres real (V293): se
 * guardan, se pisan, vuelven al default y frenan el alta de archivos. */
@DisplayName("Topes de archivos del cuaderno por curso")
class NotebookCourseSettingsIT extends AbstractIntegrationIT {
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;

  @Autowired JdbcNotebookCourseSettings repository;
  @Autowired NotebookCourseSettingsService settings;
  @Autowired NotebookSourceService sources;
  @Autowired ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcNotebookTurns turns;
  @Autowired ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook.JdbcInteractionUsage usage;
  // El docente solo cambia el cuaderno de un curso que responde con su key.
  @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
  ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatPolicy keys;

  private final UUID course = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    ownCourse(course);
    org.mockito.Mockito.doReturn(true).when(keys).personalFirst(course);
  }

  @AfterEach
  void cleanUp() {
    sources.deleteCohort(course);
    repository.delete(course);
    jdbc.update("delete from llm.agent_chat_interaction_usage where course_cohort_id = ?", course);
  }

  private static Overrides files(Long bytes, Integer count) {
    return new Overrides(new NotebookFileLimits.Overrides(bytes, count), NotebookInteractionRule.Overrides.NONE);
  }

  @Test
  void whatTheTeacherSetsIsSavedOverwrittenAndRemoved() {
    assertThat(repository.find(course)).isEmpty();

    var first = repository.save(course, files(5 * MB, null), teacher);
    assertThat(first.overrides()).isEqualTo(files(5 * MB, null));
    assertThat(first.updatedBy()).isEqualTo(teacher);
    assertThat(first.updatedAt()).isNotNull();

    repository.save(course, new Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(3, InteractionPeriod.WEEKLY)), teacher);
    assertThat(repository.find(course)).get().extracting(stored -> stored.overrides())
        .isEqualTo(new Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(3, InteractionPeriod.WEEKLY)));

    assertThat(repository.delete(course)).isTrue();
    assertThat(repository.delete(course)).isFalse();
    assertThat(repository.find(course)).isEmpty();
  }

  @Test
  void theScheduleSwitchesAndPriceRoundTripAndTheDayMustMatchThePeriod() {
    var extras = new ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras(0, 8, 30, false, false, 10L);
    var monthly = new Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(null, InteractionPeriod.MONTHLY), extras);

    repository.save(course, monthly, teacher);

    assertThat(repository.find(course)).get().extracting(stored -> stored.overrides()).isEqualTo(monthly);
    var daily = new Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(null, InteractionPeriod.DAILY), extras);
    assertThatThrownBy(() -> repository.save(course, daily, teacher))
        .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
  }

  @Test
  void theFileTopOfTheCourseStopsTheNextFile() {
    settings.update(course, new NotebookCourseSettingsService.Change(null, 1, null, null), teacher);
    var actor = CallerIdentity.ofUser(student, "req-it", null);

    sources.addFile(course, actor, "pilas.txt", "Una pila es LIFO. ".repeat(20).getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> sources.addFile(course, actor, "colas.md",
        "Una cola es FIFO. ".repeat(20).getBytes(StandardCharsets.UTF_8)))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED));
    assertThat(sources.fileLimits(course).maxFiles()).isEqualTo(1);
  }

  private ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot slot(java.time.LocalDate day) {
    return new ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot(course, student, "DAILY",
        day, ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.COURSE);
  }

  @Test
  void aRowOfAnotherOrganizationIsA404NeverALimitReached() {
    var day = java.time.LocalDate.of(2026, 11, 18);
    jdbc.update("insert into llm.agent_chat_interaction_usage (course_cohort_id, learner_id, period, period_start,"
        + " lane, organization_id, used) values (?, ?, 'DAILY', ?, 'COURSE', ?, 1)", course, student, java.sql.Date.valueOf(day),
        UUID.randomUUID());

    assertThatThrownBy(() -> usage.consume(slot(day), 5)).isInstanceOf(
        ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException.class);
  }

  @Test
  void changingThePeriodStartsANewCountInsteadOfCarryingTheOldOne() {
    var monday = java.time.LocalDate.of(2026, 11, 16);
    var weekly = new ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot(course, student,
        "WEEKLY", monday, ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.COURSE);

    assertThat(usage.consume(slot(monday), 1)).isTrue();
    assertThat(usage.consume(weekly, 1)).isTrue();
    assertThat(usage.used(slot(monday))).isEqualTo(1);
  }

  @Test
  void twoTeachersChangingDifferentFieldsAtOnceKeepBoth() throws Exception {
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    var scope = organizationScope;
    try {
      var tasks = java.util.List.<java.util.concurrent.Callable<Object>>of(
          () -> {
            try (var bound = scope.bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
              return settings.patch(course, new ar.edu.utn.frc.tup.piv.llm.application.service.notebook
                  .NotebookSettingsPatch(field(5L), absent(), absent(), absent()), teacher);
            }
          },
          () -> {
            try (var bound = scope.bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
              return settings.patch(course, new ar.edu.utn.frc.tup.piv.llm.application.service.notebook
                  .NotebookSettingsPatch(absent(), field(3), absent(), absent()), teacher);
            }
          });
      for (var result : pool.invokeAll(tasks)) {
        result.get();
      }
    } finally {
      pool.shutdown();
    }
    var stored = repository.find(course).orElseThrow().overrides().files();
    assertThat(stored.maxFileBytes()).isEqualTo(5 * MB);
    assertThat(stored.maxFiles()).isEqualTo(3);
  }

  private static <T> ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field<T> field(
      T value) {
    return ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field.of(value);
  }

  private static <T> ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field<T> absent() {
    return ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field.absent();
  }

  @Test
  void theOwnKeyLaneIsCountedApartFromTheCourseLimit() {
    var day = java.time.LocalDate.of(2026, 11, 18);
    var ownKey = new ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot(course, student, "DAILY",
        day, ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane.STUDENT_KEY);

    assertThat(usage.consume(ownKey, 1)).isTrue();
    assertThat(usage.consume(ownKey, 1)).isFalse();
    assertThat(usage.used(slot(day))).isZero();
  }

  @Test
  void manyQuestionsAtTheSameTimeNeverGoOverTheLimit() throws Exception {
    var day = java.time.LocalDate.of(2026, 11, 18);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
    var scope = organizationScope;
    try {
      var tasks = new java.util.ArrayList<java.util.concurrent.Callable<Boolean>>();
      for (int i = 0; i < 20; i++) {
        tasks.add(() -> {
          try (var bound = scope.bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
            return usage.consume(slot(day), 5);
          }
        });
      }
      long granted = 0;
      for (var result : pool.invokeAll(tasks)) {
        granted += result.get() ? 1 : 0;
      }
      assertThat(granted).isEqualTo(5);
    } finally {
      pool.shutdown();
    }
    assertThat(usage.used(slot(day))).isEqualTo(5);

    usage.release(slot(day));
    assertThat(usage.used(slot(day))).isEqualTo(4);
    assertThat(usage.used(slot(day.plusDays(1)))).isZero();
  }

  @Test
  void aTurnIsClaimedOnceUntilItIsReleasedOrItsLeaseEnds() {
    UUID key = UUID.randomUUID();
    turns.begin(course, student, key);

    assertThat(turns.claim(course, student, key, java.time.Duration.ofMinutes(2))).isTrue();
    assertThat(turns.claim(course, student, key, java.time.Duration.ofMinutes(2))).isFalse();
    turns.release(course, student, key);
    assertThat(turns.claim(course, student, key, java.time.Duration.ZERO)).isTrue();
    assertThat(turns.claim(course, student, key, java.time.Duration.ofMinutes(2))).isTrue();
  }
}
