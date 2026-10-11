import { ChangeDetectionStrategy, Component, HostListener, computed, inject, signal } from '@angular/core';
import { catchError, concatMap, defaultIfEmpty, filter, finalize, forkJoin, from, last, map, of, switchMap, take, tap, timer } from 'rxjs';
import { CandidateChainComponent } from '../candidate-chain/candidate-chain.component';
import { FailoverApiService } from '../../core/failover-api.service';
import { CandidateStatus, CandidateView, GatewayCall, Scenario, TimelineEntry } from '../../core/models';
import { SCENARIOS } from '../../core/scenarios';
import { candidateRole, messageForCall, STATUS_MESSAGES } from '../../core/human-messages';

const keys = ['demo-a', 'demo-b', 'demo-c'] as const;
const labels = ['A', 'B', 'C'] as const;
const baseCandidates = (): CandidateView[] => keys.map((key, index) => ({key, label: labels[index], status: 'IDLE'}));

@Component({
  selector: 'app-failover-demo-page', standalone: true, imports: [CandidateChainComponent], templateUrl: './demo-page.component.html', styleUrl: './demo-page.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DemoPageComponent {
  private readonly api = inject(FailoverApiService);
  readonly scenarios = SCENARIOS;
  readonly selectedId = signal(SCENARIOS[0].id);
  readonly candidates = signal<CandidateView[]>(baseCandidates());
  readonly initialized = signal(false);
  readonly backendReady = signal(false);
  readonly fakeReady = signal(false);
  readonly running = signal(false);
  readonly phase = signal('Listo para inicializar el laboratorio.');
  readonly timeline = signal<TimelineEntry[]>([]);
  readonly recentCalls = signal<GatewayCall[]>([]);
  readonly error = signal<string | null>(null);
  readonly recoverySeconds = signal<number | null>(null);
  readonly tutorialOpen = signal(false);
  readonly tutorialStep = signal(0);
  readonly technicalOpen = signal(false);
  readonly tourStep = signal(0);
  readonly tourRect = signal({top: 0, left: 0, width: 0, height: 0});
  readonly tourPopover = signal({top: 16, left: 16});
  readonly selectedScenario = computed(() => this.scenarios.find(item => item.id === this.selectedId()) ?? this.scenarios[0]);
  readonly winner = computed(() => this.candidates().find(item => item.status === 'SUCCESS'));
  readonly totalLatency = computed(() => this.recentCalls().reduce((total, call) => total + call.latency_ms, 0));
  readonly result = computed(() => {
    const values = this.candidates();
    if (this.recentCalls().length === 0) { return {title: 'Todavía no hay un resultado.', body: 'Elegí una situación y ejecutá una solicitud real para ver la decisión del Gateway.', technical: 'WAITING_FOR_REQUEST'}; }
    const winner = values.find(item => item.status === 'SUCCESS');
    if (winner) { return {title: 'La solicitud pudo completarse.', body: winner.key === 'demo-a' ? 'El modelo principal respondió y no fueron necesarios respaldos.' : `El Gateway cambió automáticamente hasta ${candidateRole(winner.key).toLowerCase()}.`, technical: `${winner.label} · ${winner.key} · SUCCESS`}; }
    if (values.some(item => item.status === 'TIMEOUT')) { return {title: 'La operación quedó sin tiempo disponible.', body: 'El límite de tiempo pertenece a toda la operación: A consumió el margen y no quedó tiempo para B.', technical: 'TIMEOUT · global deadline'}; }
    return {title: 'Ningún modelo pudo responder.', body: 'El Gateway probó los candidatos disponibles y terminó de forma controlada.', technical: 'EXHAUSTED / Tutor unavailable'};
  });
  readonly messages = STATUS_MESSAGES;
  readonly role = candidateRole;
  readonly tutorial = [
    {target: 'tour-scenarios', title: 'Elegí una situación', body: 'El fake controla las respuestas; llm-service decide el routing real.'},
    {target: 'tour-flow', title: 'Cadena A, B y C', body: 'A es el principal. B y C son respaldos usados sólo cuando corresponde.'},
    {target: 'tour-a', title: 'Modelo principal', body: 'La solicitud siempre empieza por A cuando el Circuit Breaker está cerrado.'},
    {target: 'tour-backups', title: 'Modelos de respaldo', body: 'B y C se prueban únicamente después de un fallo recuperable.'},
    {target: 'tour-concepts', title: 'Tiempo y protección', body: 'El deadline es global y el Circuit Breaker evita proveedores inestables.'},
    {target: 'tour-run', title: 'Ejecutar escenario', body: 'Este botón realiza una solicitud real al llm-service.'},
    {target: 'tour-narrator', title: 'Narrador en vivo', body: 'Explica en español la decisión real que está tomando el Gateway.'},
    {target: 'tour-console', title: 'Consola técnica', body: 'Muestra eventos reconciliados, sin prompts ni respuestas.'},
    {target: 'tour-result', title: 'Resultado final', body: 'Conserva una foto clara del recorrido, la respuesta y el detalle técnico.'},
  ] as const;
  readonly currentTour = computed(() => this.tutorial[this.tourStep()]);

  constructor() { this.refreshEnvironment(); }

  refreshEnvironment(): void {
    this.error.set(null);
    forkJoin({backend: this.api.ping().pipe(catchError(() => of(false))), fake: this.api.fakeState().pipe(switchMap(() => of(true)), catchError(() => of(false)))}).subscribe(status => {
      this.backendReady.set(status.backend); this.fakeReady.set(status.fake);
    });
  }

  initialize(): void {
    this.running.set(true); this.phase.set('Inicializando credenciales, deployments y candidatos…'); this.error.set(null);
    this.api.resetFake().pipe(switchMap(() => this.api.bootstrap()), finalize(() => this.running.set(false))).subscribe({
      next: () => { this.initialized.set(true); this.phase.set('Cadena A → B → C lista.'); this.resetVisual(); },
      error: error => this.fail('No se pudo inicializar: ' + this.message(error)),
    });
  }

  run(): void {
    if (!this.initialized() || this.running()) { return; }
    const scenario = this.selectedScenario();
    this.running.set(true); this.error.set(null); this.timeline.set([]); this.recoverySeconds.set(null); this.resetVisual();
    this.phase.set('Configurando escenario controlado…');
    this.api.resetFake().pipe(
      switchMap(() => this.api.configureFake(scenario.programs)),
      switchMap(() => scenario.evaluator ? this.executeEvaluator() : scenario.primeFailures ? this.primeBreaker(scenario) : of(undefined)),
      switchMap(() => scenario.recovery ? this.runRecovery(scenario) : this.executeOnce()),
      finalize(() => this.running.set(false)),
    ).subscribe({error: error => this.fail('La ejecución no pudo completarse: ' + this.message(error))});
  }

  private primeBreaker(scenario: Scenario) {
    this.phase.set('Provocando fallos reales para abrir el breaker de A…');
    return from(Array.from({length: scenario.primeFailures ?? 0})).pipe(
      concatMap(() => this.executeOnce(false)), last(), switchMap(() => this.executeOnce())
    );
  }

  private runRecovery(scenario: Scenario) {
    this.phase.set('Breaker abierto: preparando recuperación de A…');
    return this.api.configureFake({...scenario.programs, 'demo-a': {mode: 'success'}}).pipe(
      switchMap(() => this.countdown(5)),
      switchMap(() => this.executeOnce()),
      switchMap(() => this.executeOnce()),
    );
  }

  private countdown(seconds: number) {
    this.recoverySeconds.set(seconds); this.phase.set('Ventana de recuperación configurada: esperando probe real…');
    return timer(0, 1000).pipe(take(seconds + 1), tap(tick => this.recoverySeconds.set(Math.max(seconds - tick, 0))), last(), map(() => undefined));
  }

  private executeOnce(present = true) {
    this.phase.set('Invocando TUTOR a través del Gateway…');
    this.candidates.update(items => items.map((item, index) => index === 0 ? {...item, status: 'RUNNING'} : item));
    return this.api.calls().pipe(
      switchMap(before => this.api.tutorInteraction().pipe(catchError(error => of({error}))).pipe(switchMap(response => this.waitForCalls(before, response, present))))
    );
  }

  private waitForCalls(before: GatewayCall[], response: unknown, present: boolean) {
    return timer(100, 250).pipe(
      take(8), switchMap(() => this.api.calls()), map(calls => {
        const newCalls = calls.filter(call => !before.some(old => old.at === call.at && old.provider === call.provider && old.model === call.model));
        const tutorCalls = newCalls.filter(call => call.function === 'TUTOR' && keys.includes(call.provider as typeof keys[number]));
        return {tutorCalls, done: tutorCalls.length > 0};
      }), filter(value => value.done), take(1), defaultIfEmpty({tutorCalls: [], done: true}), map(value => { if (present) { this.applyCalls(value.tutorCalls); } })
    );
  }

  private executeEvaluator() {
    this.phase.set('Invocando EVALUATOR con su deployment único…');
    return this.api.calls().pipe(switchMap(before => this.api.bootstrap().pipe(
      switchMap(() => this.api.evaluatorDeployments()),
      map(items => items.find(item => (item.model_id ?? item.modelId) === 'demo-a')),
      switchMap(deployment => deployment ? this.api.evaluatorChat(deployment.id).pipe(catchError(error => of({error}))) : of({error: new Error('No existe deployment demo-a')})),
      switchMap(() => this.waitForEvaluatorCalls(before))
    )));
  }

  private waitForEvaluatorCalls(before: GatewayCall[]) {
    return timer(100, 250).pipe(take(8), switchMap(() => this.api.calls()), map(calls => calls.filter(call => !before.some(old => old.at === call.at && old.provider === call.provider && old.model === call.model) && call.function === 'EVALUATOR')),
      filter(calls => calls.length > 0), take(1), defaultIfEmpty([]), map(calls => {
        const call = calls[0];
        this.recentCalls.set(calls);
        this.candidates.set(baseCandidates().map((item, index) => index === 0 && call ? {...item, status: call.outcome === 'OK' ? 'SUCCESS' : 'FAILED', outcome: call.outcome, latencyMs: call.latency_ms} : item));
        this.timeline.set(call ? [{provider: call.provider, status: call.outcome === 'OK' ? 'SUCCESS' : 'FAILED', outcome: call.outcome, latencyMs: call.latency_ms}] : []);
        this.phase.set(call ? 'EVALUATOR ejecutado: no se observó failover hacia B/C.' : 'No se observó la llamada EVALUATOR a tiempo.');
      }));
  }

  private applyCalls(calls: GatewayCall[]): void {
    const mapped = keys.map((key, index) => {
      const call = calls.find(item => item.provider === key);
      if (!call) { return {...baseCandidates()[index], status: 'IDLE' as CandidateStatus}; }
      const status: CandidateStatus = call.outcome === 'OK' ? 'SUCCESS' : call.outcome === 'BREAKER_OPEN' ? 'SKIPPED' : call.outcome === 'TIMEOUT' ? 'TIMEOUT' : 'FAILED';
      return {...baseCandidates()[index], status, latencyMs: call.latency_ms, outcome: call.outcome, detail: status === 'SKIPPED' ? 'Omitido por circuit breaker' : undefined};
    });
    this.candidates.set(mapped);
    this.timeline.set(mapped.filter(item => item.status !== 'IDLE').map(item => ({provider: item.key, status: item.status, outcome: item.outcome ?? item.status, latencyMs: item.latencyMs})));
    this.recentCalls.set(calls); this.phase.set(mapped.some(item => item.status === 'SUCCESS') ? 'Ejecución terminada con respuesta real.' : 'EXHAUSTED: no quedaron candidatos disponibles.');
    this.api.usage().subscribe({error: () => undefined});
  }

  human(call: GatewayCall) { return messageForCall(call); }
  openTour(): void { this.tutorialOpen.set(true); this.tourStep.set(0); setTimeout(() => this.positionTour(), 0); }
  nextTutorial(): void { this.tourStep.update(step => Math.min(step + 1, this.tutorial.length - 1)); setTimeout(() => this.positionTour(), 0); }
  previousTutorial(): void { this.tourStep.update(step => Math.max(step - 1, 0)); setTimeout(() => this.positionTour(), 0); }
  closeTour(): void { this.tutorialOpen.set(false); }
  @HostListener('window:resize') onResize(): void { if (this.tutorialOpen()) { this.positionTour(); } }
  @HostListener('document:keydown.escape') onEscape(): void { if (this.tutorialOpen()) { this.closeTour(); } }
  private positionTour(): void {
    const target = document.getElementById(this.currentTour().target);
    if (!target) { return; }
    const padding = 16; const gap = 14; const width = 310; const height = 178; const rect = target.getBoundingClientRect();
    const spotlight = {top: rect.top - 10, left: rect.left - 10, width: rect.width + 20, height: rect.height + 20};
    this.tourRect.set(spotlight);
    const candidates = [
      {left: spotlight.left + spotlight.width + gap, top: spotlight.top},
      {left: spotlight.left - width - gap, top: spotlight.top},
      {left: spotlight.left, top: spotlight.top + spotlight.height + gap},
      {left: spotlight.left, top: spotlight.top - height - gap},
    ];
    const found = candidates.find(candidate => candidate.left >= padding && candidate.top >= padding && candidate.left + width <= window.innerWidth - padding && candidate.top + height <= window.innerHeight - padding) ?? candidates[2];
    this.tourPopover.set({left: Math.max(padding, Math.min(found.left, window.innerWidth - width - padding)), top: Math.max(padding, Math.min(found.top, window.innerHeight - height - padding))});
  }

  private resetVisual(): void { this.candidates.set(baseCandidates()); this.timeline.set([]); }
  private fail(message: string): void { this.error.set(message); this.phase.set('La demostración no se pudo completar.'); }
  private message(error: unknown): string { return error instanceof Error ? error.message : 'verificá backend, proxy y fake provider'; }
}
