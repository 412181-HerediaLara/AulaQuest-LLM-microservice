import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { GenericToast } from '@2026-p4-fe/ui';
import { GenerationRequestFormComponent } from './components/generation-request-form/generation-request-form.component';
import { GenerationRequestHistoryListComponent } from './components/generation-request-history/generation-request-history.component';
import { GenerationStatusCardComponent } from './components/generation-status-card/generation-status-card.component';
import { GeneratorHealthBarComponent } from './components/generator-health-bar/generator-health-bar.component';
import { GeneratorSetupCardComponent } from './components/generator-setup-card/generator-setup-card.component';
import { ProblemDetailCalloutComponent } from './components/problem-detail-callout/problem-detail-callout.component';
import {
  GenerationRequestPayload,
  GenerationRequestStatusView,
  GenerationRequestSummary,
  ProblemDetail,
  SetupLogEntry,
} from './models/generator.models';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [
    GenericToast,
    GeneratorHealthBarComponent,
    GeneratorSetupCardComponent,
    GenerationRequestFormComponent,
    GenerationRequestHistoryListComponent,
    GenerationStatusCardComponent,
    ProblemDetailCalloutComponent,
  ],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppComponent {
  // Salud y tema
  readonly serviceConnected = signal(true);
  readonly modelAssigned = signal(false);
  readonly currentTheme = signal<'light' | 'dark'>('dark');

  // Preparación (Setup)
  readonly isAssigning = signal(false);
  readonly setupLogs = signal<SetupLogEntry[]>([]);

  // Solicitud y estado
  readonly isSubmitting = signal(false);
  readonly activeProblem = signal<ProblemDetail | string | null>(null);
  readonly currentStatus = signal<GenerationRequestStatusView | null>(null);
  readonly isPolling = signal(false);
  readonly pollElapsedSeconds = signal(0);
  readonly requestHistory = signal<GenerationRequestSummary[]>([]);
  readonly isHistoryLoading = signal(false);

  private pollIntervalId: any = null;

  toggleTheme(): void {
    const next = this.currentTheme() === 'dark' ? 'light' : 'dark';
    this.currentTheme.set(next);
    document.documentElement.setAttribute('data-theme', next);
  }

  handleCheckHealth(): void {
    this.setupLogs.update(logs => [
      ...logs,
      {
        id: crypto.randomUUID(),
        kind: 'run',
        message: 'Verificando estado de llm-service (/api/llm/public/ping)…',
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);
  }

  handleAssign(): void {
    this.isAssigning.set(true);
    this.setupLogs.update(logs => [
      ...logs,
      {
        id: crypto.randomUUID(),
        kind: 'run',
        message: 'Aprovisionando fake-generator con perfil admin (llm.golden-set.manage)…',
        timestamp: new Date().toLocaleTimeString(),
      },
    ]);

    setTimeout(() => {
      this.isAssigning.set(false);
      this.modelAssigned.set(true);
      this.setupLogs.update(logs => [
        ...logs,
        {
          id: crypto.randomUUID(),
          kind: 'ok',
          message: 'Asignación verificada: generator → fake-generator.',
          timestamp: new Date().toLocaleTimeString(),
        },
      ]);
    }, 800);
  }

  handleValidSubmit(event: { cohortId: string; payload: GenerationRequestPayload }): void {
    this.isSubmitting.set(true);
    this.activeProblem.set(null);

    // Simulación de envío aceptado (202) y arranque de sondeo
    const newId = crypto.randomUUID();
    const newRequest: GenerationRequestStatusView = {
      id: newId,
      course_cohort_id: event.cohortId,
      status: 'SUBMITTED',
      total_questions: event.payload.total_questions,
      attempts: 0,
      created_at: new Date().toISOString(),
    };

    setTimeout(() => {
      this.isSubmitting.set(false);
      this.currentStatus.set(newRequest);
      this.requestHistory.update(list => [newRequest, ...list]);
      this.startPollingMock(newId);
    }, 500);
  }

  handleInvalidSubmit(event: { cohortId: string }): void {
    this.isSubmitting.set(true);
    setTimeout(() => {
      this.isSubmitting.set(false);
      this.activeProblem.set({
        status: 400,
        title: 'Validation Error',
        detail: 'El pedido enviado es inválido conforme a las reglas de negocio del generador.',
        violations: [
          'total_questions debe ser un entero entre 1 y 30 (recibido: 0).',
          'documents no puede ser una lista vacía.',
          'type_percent debe sumar exactamente 100%.',
        ],
      });
    }, 400);
  }

  handleSelectRequest(req: GenerationRequestSummary): void {
    this.currentStatus.set(req);
    if (req.status === 'SUBMITTED' || req.status === 'IN_PROGRESS') {
      this.startPollingMock(req.id);
    } else {
      this.stopPollingMock();
    }
  }

  handleRefreshHistory(): void {
    this.isHistoryLoading.set(true);
    setTimeout(() => {
      this.isHistoryLoading.set(false);
    }, 400);
  }

  startPollingMock(reqId: string): void {
    this.stopPollingMock();
    this.isPolling.set(true);
    this.pollElapsedSeconds.set(0);

    let seconds = 0;
    this.pollIntervalId = setInterval(() => {
      seconds += 2;
      this.pollElapsedSeconds.set(seconds);

      if (seconds === 2) {
        this.currentStatus.update(s => (s ? { ...s, status: 'IN_PROGRESS', attempts: 1 } : null));
      } else if (seconds >= 6) {
        this.currentStatus.update(s => (s ? { ...s, status: 'READY', attempts: 1 } : null));
        this.stopPollingMock();
      }
    }, 2000);
  }

  stopPollingMock(): void {
    if (this.pollIntervalId) {
      clearInterval(this.pollIntervalId);
      this.pollIntervalId = null;
    }
    this.isPolling.set(false);
  }
}
