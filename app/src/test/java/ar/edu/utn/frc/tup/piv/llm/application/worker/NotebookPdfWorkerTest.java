package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPdfRendererPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookPdfWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class NotebookPdfWorkerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final PdfConfig CONFIG = new PdfConfig("Micro", 3, null, null, true, true, true, List.of());
  private static final PdfContent CONTENT = new PdfContent("Micro", List.of(
      new PdfContent.Section("A", "texto", false)), List.of("apunte"));
  private static final NotebookPdfJobPort.Charge CHARGE =
      new NotebookPdfJobPort.Charge("DAILY", LocalDate.of(2026, 11, 22), 2);

  private final NotebookPdfJobPort jobs = mock(NotebookPdfJobPort.class);
  private final NotebookPdfWriter writer = mock(NotebookPdfWriter.class);
  private final SummaryPdfRendererPort renderer = mock(SummaryPdfRendererPort.class);
  private final NotebookPdfContext context = mock(NotebookPdfContext.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final NotebookPdfWorker worker = new NotebookPdfWorker(jobs, writer, renderer, context, organizations,
      Clock.fixed(Instant.parse("2026-11-22T12:00:00Z"), ZoneOffset.UTC));

  private static NotebookPdfJobPort.Job job(int attempts, Lane lane) {
    var plan = new SummaryPlan("Micro", "", null, List.of(new SummaryPlan.Section("s1", "A", "", null, false, false)),
        List.of(), List.of());
    return new NotebookPdfJobPort.Job(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), COURSE, STUDENT,
        new NotebookPdfJobPort.Frozen(UUID.randomUUID(), UUID.randomUUID(), plan, CONFIG,
            new NotebookPdfJobPort.Selection(Set.of(UUID.randomUUID()), Set.of())),
        lane, CHARGE, UUID.randomUUID(), attempts, new NotebookSourcePort.Trace("req", "00-t-01"));
  }

  // El adaptador corre la devolución dentro de la transacción del fallo.
  private void refundsWhenFailed(NotebookPdfJobPort.Job failed, String code) {
    when(jobs.fail(eq(failed), eq(code), any())).thenAnswer(call -> {
      call.<Runnable>getArgument(2).run();
      return true;
    });
  }

  @BeforeEach
  void setUp() {
    when(organizations.bindOrganization(any())).thenReturn(mock(OrganizationScopeContext.Binding.class));
  }

  @Test
  void withNothingQueuedItDoesNothing() {
    when(jobs.claimNext(any())).thenReturn(Optional.empty());
    assertThat(worker.processNext()).isFalse();
    worker.poll();
  }

  @Test
  void generatesRendersAndCompletes() {
    var job = job(1, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(job));
    when(writer.write(any())).thenReturn(CONTENT);
    when(renderer.render(CONTENT, CONFIG, LocalDate.of(2026, 11, 22)))
        .thenReturn(new SummaryPdfRendererPort.Rendered(new byte[] {1, 2}, 4));
    when(jobs.complete(eq(job), any(), anyInt())).thenReturn(true);

    assertThat(worker.processNext()).isTrue();

    verify(jobs).complete(job, new byte[] {1, 2}, 4);
    verify(writer, never()).condense(any(), any(), anyInt());
    var request = ArgumentCaptor.forClass(NotebookPdfWriter.Request.class);
    verify(writer).write(request.capture());
    assertThat(request.getValue().student().delegatedUserId()).isEqualTo(STUDENT);
    assertThat(request.getValue().frozen().studentKey()).isFalse();
    request.getValue().heartbeat().run();
    verify(jobs).extend(eq(job.id()), eq(job.token()), any(Duration.class));
  }

  @Test
  void condensesOnceWhenItIsTooLong() {
    var job = job(1, Lane.STUDENT_KEY);
    var shorter = new PdfContent("Micro", List.of(new PdfContent.Section("A", "corto", false)), List.of());
    when(jobs.claimNext(any())).thenReturn(Optional.of(job));
    when(writer.write(any())).thenReturn(CONTENT);
    when(writer.condense(any(), eq(CONTENT), eq(2))).thenReturn(shorter);
    when(renderer.render(eq(CONTENT), any(), any())).thenReturn(new SummaryPdfRendererPort.Rendered(new byte[1], 6));
    when(renderer.render(eq(shorter), any(), any())).thenReturn(new SummaryPdfRendererPort.Rendered(new byte[2], 4));
    when(jobs.complete(any(), any(), anyInt())).thenReturn(false);

    worker.processNext();

    verify(jobs).complete(job, new byte[2], 4);
  }

  @Test
  void retriesAModelFailureAndFailsAtTheEndGivingTheInteractionsBack() {
    var first = job(1, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(first));
    when(writer.write(any())).thenThrow(new IllegalStateException("timeout"));

    worker.processNext();
    verify(jobs).retryLater(eq(first.id()), eq(first.token()), any());
    verify(context, never()).release(any(), any(), any(), any());

    var last = job(NotebookPdfWorker.MAX_ATTEMPTS, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(last));
    refundsWhenFailed(last, NotebookPdfWorker.GENERATION_FAILED);

    worker.processNext();
    verify(context).release(COURSE, STUDENT, Lane.COURSE, CHARGE);
  }

  @Test
  void aFailureThatRetryingDoesNotFixFailsAtOnce() {
    var job = job(1, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(job));
    when(writer.write(any())).thenThrow(new NotebookPdfException("PDF_NO_MATERIAL"));
    when(jobs.fail(eq(job), eq("PDF_NO_MATERIAL"), any())).thenReturn(false);

    worker.processNext();

    verify(jobs, never()).retryLater(any(), any(), any());
    verify(context, never()).release(any(), any(), any(), any());
  }

  @Test
  void translatesWhatFailedForTheStudent() {
    assertThat(NotebookPdfWorker.codeOf(new RuntimeException(new NotebookPdfException("PDF_STUDENT_KEY_FAILED"))))
        .isEqualTo("PDF_STUDENT_KEY_FAILED");
    assertThat(NotebookPdfWorker.codeOf(mock(EconomicFailure.class))).isEqualTo("PDF_CREDITS_EXHAUSTED");
    assertThat(NotebookPdfWorker.codeOf(new CodedException(CatalogCodes.LLM_STUDENT_KEY_FAILED, "x")))
        .isEqualTo("PDF_STUDENT_KEY_FAILED");
    assertThat(NotebookPdfWorker.codeOf(new CodedException(CatalogCodes.VALIDATION_ERROR, "x")))
        .isEqualTo(NotebookPdfWorker.GENERATION_FAILED);
  }

  // Un intento que se cortó con un Error deja el trabajo RUNNING: agotados los
  // intentos, cada vuelta lo da por fallido y devuelve las interacciones.
  @Test
  void eachRoundGivesUpTheJobsThatExhaustedTheirAttemptsWithoutClosing() {
    var abandoned = job(NotebookPdfWorker.MAX_ATTEMPTS, Lane.COURSE);
    when(jobs.exhausted()).thenReturn(List.of(abandoned));
    refundsWhenFailed(abandoned, NotebookPdfWorker.GENERATION_FAILED);
    when(jobs.claimNext(any())).thenReturn(Optional.empty());

    worker.poll();

    verify(organizations).bindOrganization(abandoned.organizationId());
    verify(context).release(COURSE, STUDENT, Lane.COURSE, CHARGE);
    verify(jobs).claimNext(any());
  }

  // Si un agotado no se puede cerrar (la devolución falla y su transacción se
  // revierte), los demás se cierran igual y él queda para la vuelta siguiente.
  @Test
  void anAbandonedJobThatCannotBeClosedDoesNotStopTheOthers() {
    var stuck = job(NotebookPdfWorker.MAX_ATTEMPTS, Lane.COURSE);
    var other = job(NotebookPdfWorker.MAX_ATTEMPTS, Lane.STUDENT_KEY);
    when(jobs.exhausted()).thenReturn(List.of(stuck, other));
    when(jobs.fail(eq(stuck), any(), any())).thenThrow(new IllegalStateException("db"));
    refundsWhenFailed(other, NotebookPdfWorker.GENERATION_FAILED);

    assertThat(worker.releaseAbandoned()).isEqualTo(1);
    verify(context).release(COURSE, STUDENT, Lane.STUDENT_KEY, CHARGE);
  }

  // La devolución corre dentro de la transacción que deja fallido el trabajo.
  @Test
  void theRefundRunsInsideTheFailure() {
    var job = job(1, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(job));
    when(writer.write(any())).thenThrow(new NotebookPdfException("PDF_NO_MATERIAL"));

    worker.processNext();

    var refund = ArgumentCaptor.forClass(Runnable.class);
    verify(jobs).fail(eq(job), eq("PDF_NO_MATERIAL"), refund.capture());
    verify(context, never()).release(any(), any(), any(), any());
    refund.getValue().run();
    verify(context).release(COURSE, STUDENT, Lane.COURSE, CHARGE);
  }

  // Un trabajo que ya no se puede leer no traba la cola: queda fallido, se
  // devuelve lo cobrado y no se escribe nada.
  @Test
  void aJobThatCannotBeReadIsFailedAndRefundedWithoutWritingAnything() {
    var unreadable = new NotebookPdfJobPort.Job(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), COURSE,
        STUDENT, null, Lane.COURSE, CHARGE, UUID.randomUUID(), 1, new NotebookSourcePort.Trace("req", "00-t-01"));
    when(jobs.claimNext(any())).thenReturn(Optional.of(unreadable));
    refundsWhenFailed(unreadable, NotebookPdfWorker.UNREADABLE);

    assertThat(worker.processNext()).isTrue();

    verify(writer, never()).write(any());
    verify(context).release(COURSE, STUDENT, Lane.COURSE, CHARGE);
  }

  @Test
  void aFailureClosingTheExhaustedJobsDoesNotStopTheNextPdf() {
    when(jobs.exhausted()).thenThrow(new IllegalStateException("db"));
    when(jobs.claimNext(any())).thenReturn(Optional.empty());

    worker.poll();

    verify(jobs).claimNext(any());
  }

  @Test
  void withNothingAbandonedItReleasesNothing() {
    when(jobs.exhausted()).thenReturn(List.of());

    assertThat(worker.releaseAbandoned()).isZero();
    verify(context, never()).release(any(), any(), any(), any());
  }

  @Test
  void theRequestCarriesTheClaimOfThisAttempt() {
    var job = job(1, Lane.COURSE);
    when(jobs.claimNext(any())).thenReturn(Optional.of(job));
    when(writer.write(any())).thenReturn(CONTENT);
    when(renderer.render(any(), any(), any())).thenReturn(new SummaryPdfRendererPort.Rendered(new byte[1], 3));

    worker.processNext();

    var request = ArgumentCaptor.forClass(NotebookPdfWriter.Request.class);
    verify(writer).write(request.capture());
    assertThat(request.getValue().claim()).isEqualTo(job.token());
  }

  @Test
  void anUnexpectedFailureOfTheLoopIsOnlyLogged() {
    when(jobs.claimNext(any())).thenThrow(new IllegalStateException("db"));
    worker.poll();
  }
}
