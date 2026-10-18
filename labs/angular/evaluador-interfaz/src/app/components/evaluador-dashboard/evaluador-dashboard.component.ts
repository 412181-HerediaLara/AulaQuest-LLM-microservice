import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { GenericButton, GenericCallout, GenericEmptyState } from '@2026-p4-fe/ui';
import {
  AttemptCloseDraft,
  AttemptClosedMessage,
  HealthCheck,
  HttpExchange,
  ParsedEvent,
  ProblemDetail,
  ScenarioResult,
  WorkState,
} from '../../models/evaluador.models';
import { COHORT, LEARNER, TRANSCRIPT_PRESETS, buildAttemptClosed } from '../../scenarios/attempt-closed';
import { PIPELINE, RELATED_READS, SCENARIOS, STATUS_ROWS } from '../../scenarios/demo-content';
import { EvaluadorApiService } from '../../services/evaluador-api.service';
import { ScenarioRunnerService } from '../../services/scenario-runner.service';
import { AttemptCloseFormComponent } from '../attempt-close-form/attempt-close-form.component';
import { EvaluationPipelineComponent } from '../evaluation-pipeline/evaluation-pipeline.component';
import { EventMessageCardComponent } from '../event-message-card/event-message-card.component';
import { ProblemDetailCalloutComponent } from '../problem-detail-callout/problem-detail-callout.component';
import { RelatedReadCardComponent } from '../related-read-card/related-read-card.component';
import { ScenarioCardComponent } from '../scenario-card/scenario-card.component';
import { ServiceHealthBarComponent } from '../service-health-bar/service-health-bar.component';
import { StatusTableComponent } from '../status-table/status-table.component';
import { WorkStatusBadgeComponent } from '../work-status-badge/work-status-badge.component';

/** Cada cuánto se revisa la salud de las dependencias. */
const HEALTH_EVERY_MS = 15_000;
/** Cada cuánto se leen los eventos del intento de «Probá vos». */
const LIVE_POLL_EVERY_MS = 2_000;
/** Cuánto se espera el resultado de «Probá vos». */
const LIVE_POLL_LIMIT_MS = 60_000;

/**
 * Pantalla de la demo del evaluador (US #7084). Compone los componentes de presentación y es la
 * única que usa los servicios. Ninguna operación se reenvía sola: tras un error se muestra el
 * ProblemDetail y el usuario decide; los botones quedan deshabilitados mientras algo corre.
 */
@Component({
  selector: 'app-evaluador-dashboard',
  standalone: true,
  imports: [
    GenericButton,
    GenericCallout,
    GenericEmptyState,
    AttemptCloseFormComponent,
    EvaluationPipelineComponent,
    EventMessageCardComponent,
    ProblemDetailCalloutComponent,
    RelatedReadCardComponent,
    ScenarioCardComponent,
    ServiceHealthBarComponent,
    StatusTableComponent,
    WorkStatusBadgeComponent,
  ],
  templateUrl: './evaluador-dashboard.component.html',
  styleUrl: './evaluador-dashboard.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EvaluadorDashboardComponent {
  private readonly api = inject(EvaluadorApiService);
  private readonly runner = inject(ScenarioRunnerService);
  private readonly destroyRef = inject(DestroyRef);
  private livePoll: ReturnType<typeof setInterval> | null = null;

  readonly pipeline = PIPELINE;
  readonly scenarios = SCENARIOS;
  readonly statusRows = STATUS_ROWS;
  readonly relatedReads = RELATED_READS;
  readonly presets = TRANSCRIPT_PRESETS;
  readonly defaultCohort = COHORT;
  readonly defaultLearner = LEARNER;

  readonly health = signal<HealthCheck[]>([
    { label: 'llm-service', state: 'checking' },
    { label: 'puente Kafka', state: 'checking' },
  ]);
  readonly recoverNotice = signal<string | null>(null);
  readonly highlightedStep = signal<string | null>(null);

  readonly scenarioStates = signal<Record<string, WorkState>>({});
  readonly scenarioResults = signal<Record<string, ScenarioResult>>({});
  readonly runningAll = signal(false);
  readonly groupFilter = signal('Todos');
  readonly groups = ['Todos', ...new Set(SCENARIOS.map(s => s.group))];
  readonly visibleScenarios = computed(() => {
    const group = this.groupFilter();
    return SCENARIOS.map((scenario, index) => ({ scenario, index })).filter(
      ({ scenario }) => group === 'Todos' || scenario.group === group,
    );
  });
  readonly summary = computed<{ state: WorkState; text: string }>(() => {
    const states = Object.values(this.scenarioStates()).filter(s => s === 'ok' || s === 'fail');
    const done = states.length;
    const ok = states.filter(s => s === 'ok').length;
    if (done === 0) {
      return { state: 'idle', text: 'sin ejecutar' };
    }
    const pending = SCENARIOS.length - done;
    return {
      state: ok === done ? 'ok' : 'fail',
      text: `${ok} de ${done} anda` + (pending > 0 ? ` (${pending} sin ejecutar)` : ''),
    };
  });

  readonly liveAttemptId = signal(crypto.randomUUID());
  readonly liveMessage = signal<AttemptClosedMessage | null>(null);
  readonly liveSubmitting = signal(false);
  readonly liveStatus = signal('');
  readonly liveEvents = signal<ParsedEvent[]>([]);
  readonly liveProblem = signal<ProblemDetail | null>(null);

  readonly relatedExchanges = signal<Record<string, HttpExchange>>({});
  readonly relatedLoading = signal(false);
  readonly relatedStatus = signal('');

  constructor() {
    void this.checkHealth();
    void this.recoverThenRead();
    const healthTimer = setInterval(() => void this.checkHealth(), HEALTH_EVERY_MS);
    this.destroyRef.onDestroy(() => {
      clearInterval(healthTimer);
      this.stopLivePoll();
    });
  }

  stateOf(id: string): WorkState {
    return this.scenarioStates()[id] ?? 'idle';
  }

  resultOf(id: string): ScenarioResult | null {
    return this.scenarioResults()[id] ?? null;
  }

  stepOf(id: string) {
    return PIPELINE.find(step => step.id === id) ?? null;
  }

  stepNumberOf(id: string): number {
    return PIPELINE.findIndex(step => step.id === id) + 1;
  }

  showStep(id: string): void {
    this.highlightedStep.set(id);
    document.getElementById('step-' + id)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }

  /** Ejecuta un escenario; si ya está corriendo, no hace nada. */
  async runScenario(id: string): Promise<boolean> {
    if (this.stateOf(id) === 'running') {
      return false;
    }
    this.scenarioStates.update(states => ({ ...states, [id]: 'running' }));
    const result = await this.runner.run(id);
    const ok = result.checks.length > 0 && result.checks.every(c => c.ok);
    this.scenarioResults.update(results => ({ ...results, [id]: result }));
    this.scenarioStates.update(states => ({ ...states, [id]: ok ? 'ok' : 'fail' }));
    return ok;
  }

  /** Ejecuta todos los escenarios en orden, de cero, y refresca las lecturas. */
  async runAll(): Promise<void> {
    if (this.runningAll()) {
      return;
    }
    this.runningAll.set(true);
    this.runner.resetBase();
    try {
      for (const scenario of SCENARIOS) {
        await this.runScenario(scenario.id);
      }
    } finally {
      this.runningAll.set(false);
    }
    await this.refreshRelated();
  }

  /** Publica el cierre del formulario «Probá vos». Un error se muestra y no se reintenta. */
  async publishAttempt(draft: AttemptCloseDraft): Promise<void> {
    if (this.liveSubmitting()) {
      return;
    }
    const message = buildAttemptClosed({
      attemptId: draft.attemptId,
      cohort: draft.courseCohortId,
      learner: draft.learnerId,
      transcript: draft.transcript,
    });
    this.liveSubmitting.set(true);
    this.liveProblem.set(null);
    this.liveStatus.set('publicando…');
    const exchange = await this.runner.publish(message);
    this.liveSubmitting.set(false);
    if (exchange.status !== 200) {
      this.liveProblem.set(exchange.problem);
      this.liveStatus.set(`No se pudo publicar: HTTP ${exchange.status || 'sin respuesta'}. Revisá el aviso y reintentá vos.`);
      return;
    }
    this.liveMessage.set(message);
    this.liveStatus.set(`Publicado (eventId ${message.eventId.slice(0, 8)}…). Esperando el puntaje…`);
    await this.refreshLive();
    this.startLivePoll();
  }

  /** Reenvía exactamente el mismo evento (mismo eventId): no debería aparecer otro puntaje. */
  async resendAttempt(): Promise<void> {
    const message = this.liveMessage();
    if (!message || this.liveSubmitting()) {
      return;
    }
    this.liveSubmitting.set(true);
    const exchange = await this.runner.publish(message);
    this.liveSubmitting.set(false);
    if (exchange.status !== 200) {
      this.liveProblem.set(exchange.problem);
      this.liveStatus.set(`No se pudo reenviar: HTTP ${exchange.status || 'sin respuesta'}.`);
      return;
    }
    this.liveStatus.set('Reenviado con el mismo eventId: no debería aparecer otro puntaje.');
    this.startLivePoll();
  }

  newAttempt(): void {
    this.stopLivePoll();
    this.liveMessage.set(null);
    this.liveAttemptId.set(crypto.randomUUID());
    this.liveEvents.set([]);
    this.liveStatus.set('');
    this.liveProblem.set(null);
  }

  async refreshLive(): Promise<ParsedEvent[]> {
    const message = this.liveMessage();
    if (!message) {
      return [];
    }
    const read = await this.runner.eventsFor(message.attemptId);
    this.liveEvents.set(read.list);
    return read.list;
  }

  /** Lecturas de «Lo que rodea al evaluador», todas en paralelo. */
  async refreshRelated(): Promise<void> {
    if (this.relatedLoading()) {
      return;
    }
    this.relatedLoading.set(true);
    this.relatedStatus.set('cargando…');
    const answers = await Promise.all(
      RELATED_READS.map(async read => [read.id, await firstValueFrom(this.api.read(read.path))] as const),
    );
    this.relatedExchanges.set(Object.fromEntries(answers));
    this.relatedLoading.set(false);
    this.relatedStatus.set('actualizado ' + new Date().toLocaleTimeString());
  }

  private async recoverThenRead(): Promise<void> {
    this.recoverNotice.set(await this.runner.recoverAssignment());
    await this.refreshRelated();
  }

  private async checkHealth(): Promise<void> {
    const [service, bridge] = await Promise.all([
      firstValueFrom(this.api.ping()),
      firstValueFrom(this.api.bridgeHealth()),
    ]);
    const toCheck = (label: string, exchange: HttpExchange): HealthCheck =>
      exchange.status === 200
        ? { label, state: 'up' }
        : { label, state: 'down', detail: exchange.status ? String(exchange.status) : 'sin conexión' };
    this.health.set([toCheck('llm-service', service), toCheck('puente Kafka', bridge)]);
  }

  private startLivePoll(): void {
    this.stopLivePoll();
    const started = Date.now();
    this.livePoll = setInterval(async () => {
      const list = await this.refreshLive();
      const done = list.some(e => e.type.startsWith('SCORE_'));
      if (done || Date.now() - started > LIVE_POLL_LIMIT_MS) {
        this.stopLivePoll();
        this.liveStatus.set(done ? 'Resultado recibido.' : 'Sin resultado después de 60 s.');
      }
    }, LIVE_POLL_EVERY_MS);
  }

  private stopLivePoll(): void {
    if (this.livePoll) {
      clearInterval(this.livePoll);
      this.livePoll = null;
    }
  }
}
