package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class NotebookPdfServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT_ID = UUID.randomUUID();
  private static final UUID MESSAGE = UUID.randomUUID();
  private static final UUID CONVERSATION = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID LABEL = UUID.randomUUID();
  private static final CallerIdentity STUDENT = CallerIdentity.ofUser(STUDENT_ID, "req", "00-a-b-01");
  private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-22T10:00:00Z");
  private static final SummaryPlan PLAN = new SummaryPlan("Microservicios", "", null,
      List.of(new SummaryPlan.Section("s1", "Kafka", "", null, false, false)), List.of(), List.of());
  private static final NotebookPdfJobPort.Selection SELECTION =
      new NotebookPdfJobPort.Selection(Set.of(UUID.randomUUID()), Set.of());

  private final SummaryPlanService plans = mock(SummaryPlanService.class);
  private final NotebookPdfSettingsService settings = mock(NotebookPdfSettingsService.class);
  private final NotebookPdfJobPort jobs = mock(NotebookPdfJobPort.class);
  private final NotebookSourcePort sources = mock(NotebookSourcePort.class);
  private final NotebookFileGate files = mock(NotebookFileGate.class);
  private final NotebookPdfContext context = mock(NotebookPdfContext.class);
  private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
  private final NotebookPdfService service =
      new NotebookPdfService(plans, settings, new NotebookPdfStores(jobs, sources, files), context,
          manager);

  private static NotebookSource source(NotebookSourceKind kind, NotebookSourceState state, String failure) {
    return new NotebookSource(UUID.randomUUID(), COURSE, STUDENT_ID, kind, "Microservicios", null, state, failure,
        AT, true);
  }

  private static PdfConfig config(int pages) {
    return new PdfConfig("Microservicios", pages, null, null, true, true, true, List.of(LABEL));
  }

  @BeforeEach
  void ready() {
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(context.properties()).thenReturn(new NotebookPdfProperties(true, 100, 1000));
    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(true, 10));
    when(jobs.sourceByKey(any(), any(), any())).thenReturn(Optional.empty());
    when(plans.requireSummary(COURSE, STUDENT, MESSAGE)).thenReturn(
        new SummaryPlanPort.SummaryRef(MESSAGE, CONVERSATION, true));
    when(plans.find(COURSE, STUDENT_ID, MESSAGE)).thenReturn(Optional.of(
        new SummaryPlanPort.Stored(MESSAGE, PLAN, 1, AT)));
    when(context.lane(COURSE, STUDENT)).thenReturn(Lane.COURSE);
    when(context.selection(COURSE, STUDENT, CONVERSATION)).thenReturn(SELECTION);
  }

  @Test
  void queuesThePdfChargingOneInteractionEveryTwoPages() {
    var charge = new NotebookPdfJobPort.Charge("DAILY", LocalDate.of(2026, 11, 22), 2);
    when(context.charge(COURSE, STUDENT_ID, Lane.COURSE, 2)).thenReturn(charge);
    var created = source(NotebookSourceKind.PDF, NotebookSourceState.QUEUED, null);
    when(sources.insert(any())).thenReturn(created);
    when(sources.find(created.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(created));

    var result = service.request(COURSE, STUDENT, MESSAGE, config(4), KEY);

    assertThat(result).isEqualTo(created);
    verify(files).requireRoom(COURSE, STUDENT_ID, NotebookSourceKind.PDF);
    var job = ArgumentCaptor.forClass(NotebookPdfJobPort.NewJob.class);
    verify(jobs).insert(job.capture());
    assertThat(job.getValue().frozen().plan()).isEqualTo(PLAN);
    assertThat(job.getValue().frozen().selection()).isEqualTo(SELECTION);
    assertThat(job.getValue().charge()).isEqualTo(charge);
    assertThat(job.getValue().key()).isEqualTo(KEY);
    assertThat(job.getValue().trace().requestId()).isEqualTo("req");
    var inserted = ArgumentCaptor.forClass(NotebookSourcePort.NewSource.class);
    verify(sources).insert(inserted.capture());
    assertThat(inserted.getValue().kind()).isEqualTo(NotebookSourceKind.PDF);
    assertThat(inserted.getValue().content().hash()).hasSize(64);
    verify(context).label(COURSE, STUDENT, created.id(), List.of(LABEL));
  }

  // Las etiquetas van dentro del alta: si fallan, se revierte todo (fuente,
  // trabajo y cobro) en vez de dejar un PDF cobrado detrás de un error.
  @Test
  void aFailureLabellingThePdfRollsTheWholeRequestBack() {
    var created = source(NotebookSourceKind.PDF, NotebookSourceState.QUEUED, null);
    when(sources.insert(any())).thenReturn(created);
    org.mockito.Mockito.doThrow(new IllegalStateException("db")).when(context)
        .label(COURSE, STUDENT, created.id(), List.of(LABEL));

    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY))
        .isInstanceOf(IllegalStateException.class);
    verify(manager).rollback(any());
    verify(manager, never()).commit(any());
  }

  @Test
  void theSameKeyReturnsTheSamePdf() {
    var created = source(NotebookSourceKind.PDF, NotebookSourceState.QUEUED, null);
    when(jobs.sourceByKey(COURSE, STUDENT_ID, KEY)).thenReturn(Optional.of(created.id()));
    when(sources.find(created.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(created));

    assertThat(service.request(COURSE, STUDENT, MESSAGE, config(2), KEY)).isEqualTo(created);
    verify(jobs, never()).insert(any());
  }

  // Doble clic: el segundo pedido no vio la clave antes del lock, pero la ve
  // con el lock tomado y devuelve el mismo PDF sin cobrar ni etiquetar de nuevo.
  @Test
  void aSimultaneousRequestWithTheSameKeyGetsTheSamePdfInsteadOfAConflict() {
    var created = source(NotebookSourceKind.PDF, NotebookSourceState.QUEUED, null);
    when(jobs.sourceByKey(COURSE, STUDENT_ID, KEY)).thenReturn(Optional.empty(), Optional.of(created.id()));
    when(jobs.hasActive(COURSE, STUDENT_ID)).thenReturn(true);
    when(sources.find(created.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(created));

    assertThat(service.request(COURSE, STUDENT, MESSAGE, config(2), KEY)).isEqualTo(created);
    verify(sources).lockOwner(COURSE, STUDENT_ID);
    verify(context, never()).charge(any(), any(), any(), anyInt());
    verify(jobs, never()).insert(any());
    verify(context, never()).label(any(), any(), any(), any());
  }

  @Test
  void onlyTheLastSummaryOfTheConversationBecomesAPdf() {
    when(plans.requireSummary(COURSE, STUDENT, MESSAGE)).thenReturn(
        new SummaryPlanPort.SummaryRef(MESSAGE, CONVERSATION, false));

    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY))
        .extracting(failure -> ((CodedException) failure).code())
        .isEqualTo(CatalogCodes.LLM_NOTEBOOK_PLAN_NOT_LATEST);
    verify(sources, never()).insert(any());
  }

  @Test
  void refusesWhenOffWithoutPlanOrOverThePages() {
    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(false, 10));
    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_DISABLED);

    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(true, 6));
    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(7), KEY))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.VALIDATION_ERROR);

    when(plans.find(COURSE, STUDENT_ID, MESSAGE)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PLAN_EMPTY);
  }

  // El 409 dice quién lo apagó, en orden: el servicio, el ADMIN, el docente.
  @Test
  void theRefusalSaysWhichSwitchIsOff() {
    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(false, 10));
    when(settings.switchedOffBy(COURSE)).thenReturn("COURSE");
    assertThat(reasonOfRequest()).isEqualTo("COURSE");
    when(settings.switchedOffBy(COURSE)).thenReturn("ORGANIZATION");
    assertThat(reasonOfRequest()).isEqualTo("ORGANIZATION");

    when(context.properties()).thenReturn(new NotebookPdfProperties(false, 100, 1000));
    assertThat(reasonOfRequest()).isEqualTo("SERVICE");
    verify(sources, never()).insert(any());
  }

  private Object reasonOfRequest() {
    var failure = catchThrowableOfType(CodedException.class,
        () -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY));
    assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_DISABLED);
    return failure.params().get("reason");
  }

  @Test
  void withTheOwnKeyThereIsNoCoursePageLimitButTheTechnicalGuardStays() {
    when(context.lane(COURSE, STUDENT)).thenReturn(Lane.STUDENT_KEY);
    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(true, 2));
    var created = source(NotebookSourceKind.PDF, NotebookSourceState.QUEUED, null);
    when(sources.insert(any())).thenReturn(created);
    when(sources.find(created.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(created));

    service.request(COURSE, STUDENT, MESSAGE, config(40), KEY);
    verify(context).charge(COURSE, STUDENT_ID, Lane.STUDENT_KEY, 20);

    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(101), UUID.randomUUID()))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void onlyOnePdfAtATime() {
    when(jobs.hasActive(COURSE, STUDENT_ID)).thenReturn(true);

    assertThatThrownBy(() -> service.request(COURSE, STUDENT, MESSAGE, config(2), KEY))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_IN_PROGRESS);
    verify(sources, never()).insert(any());
  }

  @Test
  void reportsTheStatusForTheModal() {
    when(context.lane(COURSE, STUDENT)).thenReturn(Lane.STUDENT_KEY);
    assertThat(service.status(COURSE, STUDENT)).isEqualTo(new NotebookPdfService.Status(true, null, 100, 2));
    when(context.lane(COURSE, STUDENT)).thenReturn(Lane.COURSE);
    assertThat(service.status(COURSE, STUDENT).maxPages()).isEqualTo(10);
  }

  @Test
  void retriesAGenerationFailureChargingAgain() {
    var failed = source(NotebookSourceKind.PDF, NotebookSourceState.FAILED, "PDF_GENERATION_FAILED");
    when(jobs.failed(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(
        new NotebookPdfJobPort.Failed(Lane.COURSE, 3)));
    when(sources.find(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(failed));
    var charge = new NotebookPdfJobPort.Charge("DAILY", LocalDate.of(2026, 11, 22), 2);
    when(context.charge(COURSE, STUDENT_ID, Lane.COURSE, 2)).thenReturn(charge);
    when(jobs.requeue(failed.id(), COURSE, STUDENT_ID, charge)).thenReturn(true);

    assertThat(service.retryGeneration(COURSE, STUDENT, failed.id())).isTrue();

    when(jobs.requeue(failed.id(), COURSE, STUDENT_ID, charge)).thenReturn(false);
    assertThat(service.retryGeneration(COURSE, STUDENT, failed.id())).isFalse();
  }

  // Reintentar vuelve a cobrar, así que rigen las reglas de hoy: si el docente
  // apagó el PDF o bajó las hojas, no se encola ni se cobra.
  @Test
  void retryingAppliesTheRulesInForceBeforeChargingAgain() {
    var failed = source(NotebookSourceKind.PDF, NotebookSourceState.FAILED, "PDF_GENERATION_FAILED");
    when(jobs.failed(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(
        new NotebookPdfJobPort.Failed(Lane.COURSE, 8)));
    when(sources.find(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(failed));

    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(false, 10));
    assertThatThrownBy(() -> service.retryGeneration(COURSE, STUDENT, failed.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_DISABLED);

    when(settings.rules(COURSE)).thenReturn(new NotebookPdfSettingsService.Rules(true, 6));
    assertThatThrownBy(() -> service.retryGeneration(COURSE, STUDENT, failed.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.VALIDATION_ERROR);
    verify(context, never()).charge(any(), any(), any(), anyInt());
    verify(jobs, never()).requeue(any(), any(), any(), any());
  }

  @Test
  void leavesOtherRetriesToTheReadingQueue() {
    var file = source(NotebookSourceKind.FILE, NotebookSourceState.FAILED, "SOURCE_UNREACHABLE");
    when(jobs.failed(file.id(), COURSE, STUDENT_ID)).thenReturn(Optional.empty());
    assertThat(service.retryGeneration(COURSE, STUDENT, file.id())).isFalse();

    var terminal = source(NotebookSourceKind.PDF, NotebookSourceState.FAILED, "PDF_NO_MATERIAL");
    when(jobs.failed(terminal.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(
        new NotebookPdfJobPort.Failed(Lane.COURSE, 3)));
    when(sources.find(terminal.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(terminal));
    assertThat(service.retryGeneration(COURSE, STUDENT, terminal.id())).isFalse();

    var busy = source(NotebookSourceKind.PDF, NotebookSourceState.FAILED, "PDF_GENERATION_FAILED");
    when(jobs.failed(busy.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(
        new NotebookPdfJobPort.Failed(Lane.COURSE, 3)));
    when(sources.find(busy.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(busy));
    when(jobs.hasActive(COURSE, STUDENT_ID)).thenReturn(true);
    assertThatThrownBy(() -> service.retryGeneration(COURSE, STUDENT, busy.id())).isInstanceOf(CodedException.class);
  }

  @Test
  void downloadsOnlyAReadyPdfOfTheStudent() {
    var pdf = source(NotebookSourceKind.PDF, NotebookSourceState.READY, null);
    var note = source(NotebookSourceKind.NOTE, NotebookSourceState.READY, null);
    when(sources.find(pdf.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(pdf));
    when(sources.find(note.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(note));
    var file = new NotebookPdfJobPort.StoredFile("Micro", new byte[] {1}, 3);
    when(jobs.file(pdf.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(file));
    when(jobs.pages(eq(COURSE), eq(STUDENT_ID), any())).thenReturn(Map.of(pdf.id(), 3));

    assertThat(service.download(COURSE, STUDENT, pdf.id())).isEqualTo(file);
    assertThat(service.pages(COURSE, STUDENT_ID, List.of(pdf.id()))).containsEntry(pdf.id(), 3);
    assertThatThrownBy(() -> service.download(COURSE, STUDENT, note.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
    when(jobs.file(pdf.id(), COURSE, STUDENT_ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.download(COURSE, STUDENT, pdf.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_PDF_NOT_READY);
    assertThatThrownBy(() -> service.download(COURSE, STUDENT, UUID.randomUUID()))
        .isInstanceOf(CodedException.class);
  }

  // Un PDF que falló al generarse no tiene archivo ni lo va a tener: no es «todavía».
  @Test
  void aPdfThatFailedToBeGeneratedIsNotFoundInsteadOfNotReady() {
    var failed = source(NotebookSourceKind.PDF, NotebookSourceState.FAILED, "PDF_GENERATION_FAILED");
    when(sources.find(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.of(failed));
    when(jobs.file(failed.id(), COURSE, STUDENT_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.download(COURSE, STUDENT, failed.id()))
        .extracting(failure -> ((CodedException) failure).code()).isEqualTo(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND);
  }
}
