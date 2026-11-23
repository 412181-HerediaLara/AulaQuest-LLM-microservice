package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Lo que el cuaderno suma para el PDF: el runtime guarda y lee planes, un PDF ocupa un lugar de
 * archivo y sus fallos se explican al alumno. */
class NotebookPdfRuntimeHooksTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID MESSAGE = UUID.randomUUID();
  private static final SummaryPlan PLAN = new SummaryPlan("Micro", "", null,
      List.of(new SummaryPlan.Section("s1", "A", "", null, false, false)), List.of(), List.of());

  @Test
  void theRuntimeSavesAndReadsPlansOnlyWhenTheyAreDeployed() {
    var runtime = new NotebookRuntime(mock(NotebookRetrieval.class), mock(NotebookSourceService.class),
        mock(SupportPolicyPort.class), mock(TutorProfileService.class), mock(NotebookTurnService.class), 4000);
    assertThat(runtime.summaryPlan(COURSE, STUDENT, MESSAGE)).isEmpty();
    runtime.saveSummaryPlan(COURSE, STUDENT, MESSAGE, PLAN);

    var plans = mock(SummaryPlanService.class);
    when(plans.find(COURSE, STUDENT, MESSAGE)).thenReturn(Optional.of(
        new SummaryPlanPort.Stored(MESSAGE, PLAN, 1, OffsetDateTime.now())));
    runtime.useSummaryPlans(plans);
    assertThat(runtime.summaryPlan(COURSE, STUDENT, MESSAGE)).contains(PLAN);
    runtime.saveSummaryPlan(COURSE, STUDENT, MESSAGE, PLAN);
    verify(plans).saveProposed(COURSE, STUDENT, MESSAGE, PLAN);
  }

  @Test
  void aPdfTakesAFilePlaceAndNotALinkOrNotePlace() {
    var courses = mock(NotebookCourseSettingsService.class);
    when(courses.policy(COURSE)).thenReturn(new NotebookCoursePolicy(new NotebookFileLimits(1024, 2, 5),
        new NotebookInteractionRule(40, InteractionPeriod.DAILY)));
    var sources = mock(NotebookSourcePort.class);
    when(sources.countByKind(COURSE, STUDENT, NotebookSourceKind.FILE)).thenReturn(1);
    when(sources.countByKind(COURSE, STUDENT, NotebookSourceKind.PDF)).thenReturn(1);
    when(sources.count(COURSE, STUDENT)).thenReturn(2);
    var gate = new NotebookFileGate(courses, sources);

    assertThatThrownBy(() -> gate.requireRoom(COURSE, STUDENT, NotebookSourceKind.PDF))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_FILE_LIMIT_REACHED);
    gate.requireRoom(COURSE, STUDENT, NotebookSourceKind.NOTE);
    assertThat(NotebookSourceKind.PDF.countsAsFile()).isTrue();
    assertThat(NotebookSourceKind.NOTE.countsAsFile()).isFalse();
  }

  @Test
  void explainsThePdfFailures() {
    assertThat(NotebookFailure.of("PDF_GENERATION_FAILED").retryable()).isTrue();
    assertThat(NotebookFailure.of("PDF_CREDITS_EXHAUSTED").retryable()).isTrue();
    assertThat(NotebookFailure.of("PDF_STUDENT_KEY_FAILED").retryable()).isTrue();
    assertThat(NotebookFailure.of("PDF_NO_MATERIAL").retryable()).isFalse();
    assertThat(new NotebookPdfException("X").code()).isEqualTo("X");
    var properties = new NotebookPdfProperties(true, 100, 60000);
    assertThat(properties.invocationTimeoutMs()).isEqualTo(60000);
  }
}
