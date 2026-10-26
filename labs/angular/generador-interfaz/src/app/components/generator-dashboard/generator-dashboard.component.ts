import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription, finalize, forkJoin, interval, of, switchMap, timer } from 'rxjs';
import { ToastService } from '@2026-p4-fe/ui';
import {
  DraftCounts,
  DraftQuestion,
  DraftView,
  GenerationRequestPayload,
  GenerationRequestStatusView,
  GenerationRequestSummary,
  ProblemDetail,
  QuestionActionResult,
  QuestionEditionPayload,
  QuestionReviewStatus,
  SetupLogEntry,
} from '../../models/generator.models';
import { GeneratorService } from '../../services/generator.service';
import { DraftQuestionListComponent } from '../draft-question-list/draft-question-list.component';
import { DraftVersionBarComponent } from '../draft-version-bar/draft-version-bar.component';
import { GenerationRequestFormComponent } from '../generation-request-form/generation-request-form.component';
import { GenerationRequestHistoryListComponent } from '../generation-request-history/generation-request-history.component';
import { GenerationStatusCardComponent } from '../generation-status-card/generation-status-card.component';
import { GeneratorHealthBarComponent } from '../generator-health-bar/generator-health-bar.component';
import { GeneratorSetupCardComponent } from '../generator-setup-card/generator-setup-card.component';
import { ProblemDetailCalloutComponent } from '../problem-detail-callout/problem-detail-callout.component';

/**
 * Dashboard integrador de la demo del generador de evaluaciones (EP-11).
 * Orquesta todos los componentes standalone con llamadas HTTP a través del API Gateway
 * y maneja trazabilidad, sondeo de estados y errores ProblemDetail RFC 7807.
 */
@Component({
  selector: 'app-generator-dashboard',
  standalone: true,
  imports: [
    GeneratorHealthBarComponent,
    GeneratorSetupCardComponent,
    GenerationRequestFormComponent,
    GenerationRequestHistoryListComponent,
    GenerationStatusCardComponent,
    DraftVersionBarComponent,
    DraftQuestionListComponent,
    ProblemDetailCalloutComponent,
  ],
  templateUrl: './generator-dashboard.component.html',
  styleUrl: './generator-dashboard.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GeneratorDashboardComponent implements OnInit {
  private readonly service = inject(GeneratorService);
  private readonly toast = inject(ToastService);
  private readonly destroyRef = inject(DestroyRef);

  // Salud y tema
  readonly serviceConnected = signal(true);
  readonly modelAssigned = signal(false);
  readonly currentTheme = signal<'light' | 'dark'>('dark');

  // Preparación (Setup)
  readonly isAssigning = signal(false);
  readonly setupLogs = signal<SetupLogEntry[]>([]);

  // Cohorte y solicitudes
  readonly currentCohortId = signal('77777777-7777-7777-7777-777777777777');
  readonly isSubmitting = signal(false);
  readonly activeProblem = signal<ProblemDetail | string | null>(null);
  readonly currentStatus = signal<GenerationRequestStatusView | null>(null);
  readonly isPolling = signal(false);
  readonly pollElapsedSeconds = signal(0);
  readonly requestHistory = signal<GenerationRequestSummary[]>([]);
  readonly isHistoryLoading = signal(false);

  // Borrador y preguntas
  readonly currentDraft = signal<DraftView | null>(null);
  readonly isDraftBusy = signal(false);
  readonly questionMutatingId = signal<string | null>(null);
  readonly questionResults = signal<Record<string, QuestionActionResult>>({});

  private pollSubscription: Subscription | null = null;

  ngOnInit(): void {
    this.checkHealth();
    this.checkAssignment();
    this.loadHistory();

    // Verificación periódica de conectividad cada 15 segundos
    interval(15000)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.checkHealth());
  }

  toggleTheme(): void {
    const next = this.currentTheme() === 'dark' ? 'light' : 'dark';
    this.currentTheme.set(next);
    document.documentElement.setAttribute('data-theme', next);
  }

  checkHealth(): void {
    this.service.ping().subscribe({
      next: () => this.serviceConnected.set(true),
      error: () => this.serviceConnected.set(false),
    });
  }

  checkAssignment(): void {
    this.service.checkModelAssignment().subscribe({
      next: assigned => this.modelAssigned.set(assigned),
      error: () => this.modelAssigned.set(false),
    });
  }

  handleAssign(): void {
    this.isAssigning.set(true);
    this.logSetup('Iniciando aprovisionamiento de fake-generator…', 'run');

    this.service.setupFakeGenerator().subscribe({
      next: depId => {
        this.isAssigning.set(false);
        this.modelAssigned.set(true);
        this.logSetup(`Asignación confirmada: generator → fake-generator (${depId}).`, 'ok');
        this.toast.show({ message: 'Modelo generator asignado exitosamente.', tone: 'green' });
      },
      error: (err: ProblemDetail) => {
        this.isAssigning.set(false);
        const msg = GeneratorService.formatProblem(err);
        this.logSetup(`Fallo al asignar modelo: ${msg}`, 'fail');
        this.activeProblem.set(err);
      },
    });
  }

  handleValidSubmit(event: { cohortId: string; payload: GenerationRequestPayload }): void {
    this.currentCohortId.set(event.cohortId);
    this.isSubmitting.set(true);
    this.activeProblem.set(null);

    this.service.createGenerationRequest(event.cohortId, event.payload).subscribe({
      next: req => {
        this.isSubmitting.set(false);
        this.currentStatus.set(req);
        this.toast.show({ message: `Pedido ${req.id} encolado con éxito.`, tone: 'cyan' });
        this.loadHistory();
        this.startPolling(event.cohortId, req.id);
      },
      error: (err: ProblemDetail) => {
        this.isSubmitting.set(false);
        this.activeProblem.set(err);
      },
    });
  }

  handleInvalidSubmit(event: { cohortId: string }): void {
    this.isSubmitting.set(true);
    const invalidPayload: any = {
      kind: 'THEORY',
      total_questions: 0,
      type_percent: { MULTIPLE_CHOICE: 100 },
      difficulty_percent: { MEDIUM: 100 },
      documents: [],
    };

    this.service.createGenerationRequest(event.cohortId, invalidPayload).subscribe({
      next: () => {
        this.isSubmitting.set(false);
      },
      error: (err: ProblemDetail) => {
        this.isSubmitting.set(false);
        this.activeProblem.set(err);
      },
    });
  }

  handleSelectRequest(req: GenerationRequestSummary): void {
    this.currentStatus.set(req);
    if (req.status === 'PENDING' || req.status === 'GENERATING') {
      this.startPolling(this.currentCohortId(), req.id);
    } else if (req.status === 'READY') {
      this.stopPolling();
      this.loadDraft(this.currentCohortId(), req.id);
    } else {
      this.stopPolling();
      this.currentDraft.set(null);
    }
  }

  loadHistory(): void {
    this.isHistoryLoading.set(true);
    this.service.listGenerationRequests(this.currentCohortId()).subscribe({
      next: list => {
        this.isHistoryLoading.set(false);
        this.requestHistory.set(list);
      },
      error: () => this.isHistoryLoading.set(false),
    });
  }

  startPolling(cohortId: string, requestId: string): void {
    this.stopPolling();
    this.isPolling.set(true);
    this.pollElapsedSeconds.set(0);

    const started = Date.now();
    this.pollSubscription = timer(0, 2000)
      .pipe(
        takeUntilDestroyed(this.destroyRef),
        switchMap(() => {
          this.pollElapsedSeconds.set(Math.round((Date.now() - started) / 1000));
          return this.service.getGenerationRequestStatus(cohortId, requestId);
        }),
      )
      .subscribe({
        next: status => {
          this.currentStatus.set(status);
          if (status.status === 'READY') {
            this.stopPolling();
            this.toast.show({ message: '¡Generación completada! Cargando borrador.', tone: 'green' });
            this.loadDraft(cohortId, requestId);
          } else if (status.status === 'FAILED') {
            this.stopPolling();
            this.toast.show({ message: `Generación fallida: ${status.failure_code ?? ''}`, tone: 'red' });
          } else if (Date.now() - started > 120000) {
            this.stopPolling();
            this.activeProblem.set('El pedido no finalizó en 120 segundos. Detenido por tiempo límite.');
          }
        },
        error: (err: ProblemDetail) => {
          this.stopPolling();
          this.activeProblem.set(err);
        },
      });
  }

  stopPolling(): void {
    if (this.pollSubscription) {
      this.pollSubscription.unsubscribe();
      this.pollSubscription = null;
    }
    this.isPolling.set(false);
  }

  loadDraft(cohortId: string, requestId: string, version?: number): void {
    this.isDraftBusy.set(true);
    this.service.getDraft(cohortId, requestId, version).subscribe({
      next: draft => {
        this.isDraftBusy.set(false);
        this.currentDraft.set(draft);
      },
      error: (err: ProblemDetail) => {
        this.isDraftBusy.set(false);
        this.activeProblem.set(err);
      },
    });
  }

  handleSaveQuestion(event: { questionId: string; payload: QuestionEditionPayload }): void {
    const s = this.currentStatus();
    if (!s) return;
    const cohortId = this.currentCohortId();
    this.questionMutatingId.set(event.questionId);

    this.service.saveQuestionEdition(cohortId, s.id, event.questionId, event.payload).subscribe({
      next: () => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [event.questionId]: { kind: 'ok', message: 'Pregunta guardada.' },
        }));
        this.loadDraft(cohortId, s.id, this.currentDraft()?.version);
      },
      error: (err: ProblemDetail) => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [event.questionId]: { kind: 'fail', message: GeneratorService.formatProblem(err), problemDetail: err },
        }));
      },
    });
  }

  handleReviewStatus(event: { questionId: string; status: QuestionReviewStatus }): void {
    const s = this.currentStatus();
    if (!s) return;
    const cohortId = this.currentCohortId();
    this.questionMutatingId.set(event.questionId);

    this.service.updateReviewStatus(cohortId, s.id, event.questionId, event.status).subscribe({
      next: () => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [event.questionId]: { kind: 'ok', message: event.status },
        }));
        this.loadDraft(cohortId, s.id, this.currentDraft()?.version);
      },
      error: (err: ProblemDetail) => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [event.questionId]: { kind: 'fail', message: GeneratorService.formatProblem(err), problemDetail: err },
        }));
      },
    });
  }

  handleRegenerateQuestion(questionId: string): void {
    const s = this.currentStatus();
    if (!s) return;
    const cohortId = this.currentCohortId();
    this.questionMutatingId.set(questionId);

    this.service.regenerateQuestion(cohortId, s.id, questionId).subscribe({
      next: () => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [questionId]: { kind: 'ok', message: 'Pregunta regenerada exitosamente.' },
        }));
        this.loadDraft(cohortId, s.id, this.currentDraft()?.version);
      },
      error: (err: ProblemDetail) => {
        this.questionMutatingId.set(null);
        this.questionResults.update(map => ({
          ...map,
          [questionId]: { kind: 'fail', message: GeneratorService.formatProblem(err), problemDetail: err },
        }));
      },
    });
  }

  handleApproveAllPending(): void {
    const draft = this.currentDraft();
    const s = this.currentStatus();
    if (!draft || !s) return;

    const pending = draft.questions.filter(q => q.review_status === 'PENDING' && !q.generation_failed);
    if (!pending.length) return;

    this.isDraftBusy.set(true);
    const cohortId = this.currentCohortId();
    const requestId = s.id;
    const calls = pending.map(q =>
      this.service.updateReviewStatus(cohortId, requestId, q.id, 'APPROVED')
    );

    forkJoin(calls)
      .pipe(
        finalize(() => this.isDraftBusy.set(false))
      )
      .subscribe({
        next: () => {
          this.toast.show({ message: `${pending.length} preguntas aprobadas.`, tone: 'green' });
          this.loadDraft(cohortId, requestId, draft.version);
        },
        error: (err: ProblemDetail) => {
          this.activeProblem.set(err);
          this.loadDraft(cohortId, requestId, draft.version);
        },
      });
  }

  handleApproveSet(event: { acknowledgeRetiredSources: boolean }): void {
    const s = this.currentStatus();
    if (!s) return;
    const cohortId = this.currentCohortId();
    this.isDraftBusy.set(true);

    this.service.approveSet(cohortId, s.id, event.acknowledgeRetiredSources).subscribe({
      next: () => {
        this.isDraftBusy.set(false);
        this.toast.show({ message: '¡Conjunto de preguntas aprobado formalmente!', tone: 'green' });
        this.loadDraft(cohortId, s.id, this.currentDraft()?.version);
      },
      error: (err: ProblemDetail) => {
        this.isDraftBusy.set(false);
        this.activeProblem.set(err);
      },
    });
  }

  handleNewVersion(): void {
    const s = this.currentStatus();
    if (!s) return;
    const cohortId = this.currentCohortId();
    this.isDraftBusy.set(true);

    this.service.createNewVersion(cohortId, s.id).subscribe({
      next: ({ nextVersion }) => {
        this.isDraftBusy.set(false);
        this.toast.show({ message: `Nueva versión v${nextVersion} abierta.`, tone: 'cyan' });
        this.loadDraft(cohortId, s.id, nextVersion);
      },
      error: (err: ProblemDetail) => {
        this.isDraftBusy.set(false);
        this.activeProblem.set(err);
      },
    });
  }

  private logSetup(message: string, kind: 'ok' | 'fail' | 'run'): void {
    this.setupLogs.update(logs => [
      ...logs,
      {
        id: crypto.randomUUID(),
        message,
        kind,
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);
  }
}
