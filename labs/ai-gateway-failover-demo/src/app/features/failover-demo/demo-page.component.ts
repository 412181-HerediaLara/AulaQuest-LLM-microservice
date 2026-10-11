import { ChangeDetectionStrategy, Component, HostListener, computed, inject, signal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { catchError, concatMap, defaultIfEmpty, filter, finalize, forkJoin, from, last, map, Observable, of, switchMap, take, tap, throwError, timer } from 'rxjs';
import { CandidateChainComponent } from '../candidate-chain/candidate-chain.component';
import { FailoverApiService } from '../../core/failover-api.service';
import { CandidateStatus, CandidateView, DemoFailure, GatewayCall, Scenario, TimelineEntry } from '../../core/models';
import { SCENARIOS } from '../../core/scenarios';
import { candidateRole, STATUS_MESSAGES } from '../../core/human-messages';
import { callsAddedSince, consoleLine, journey, overlaySegments, placePopover, spotlightGeometry, summary } from '../../core/demo-presentation';
import { LOCAL_DEMO_BREAKER } from '../../core/local-demo-config';

const keys = ['demo-a', 'demo-b', 'demo-c'] as const;
const labels = ['A', 'B', 'C'] as const;
const baseCandidates = (): CandidateView[] => keys.map((key, index) => ({key, label: labels[index], status: 'IDLE'}));
type RequestMode = { present: boolean; recoveryProbe?: boolean };
type Environment = { backend: boolean; fake: boolean };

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
  readonly noObservedCalls = signal(false);
  readonly error = signal<DemoFailure | null>(null);
  readonly recoverySeconds = signal<number | null>(null);
  readonly preparation = signal<string | null>(null);
  readonly tutorialOpen = signal(false);
  readonly tutorialStep = signal(0);
  readonly technicalOpen = signal(false);
  readonly consoleOpen = signal(false);
  readonly replaying = signal(false);
  readonly recoveryVerified = signal(false);
  readonly explainedSteps = computed(() => this.noObservedCalls()
    ? ['La interacción TUTOR respondió, pero no se observaron llamadas de Gateway dentro del tiempo de consulta.', 'No se infiere una ruta de failover cuando no hay eventos observados.']
    : journey(this.recentCalls(), this.recoveryVerified()));
  readonly logLine = consoleLine;
  readonly tourStep = signal(0);
  readonly tourRect = signal({top: 0, left: 0, width: 0, height: 0});
  readonly tourPopover = signal({top: 16, left: 16});
  readonly tourOverlays = computed(() => overlaySegments(this.tourRect(), window.innerWidth, window.innerHeight));
  readonly selectedScenario = computed(() => this.scenarios.find(item => item.id === this.selectedId()) ?? this.scenarios[0]);
  readonly winner = computed(() => this.candidates().find(item => item.status === 'SUCCESS'));
  readonly totalLatency = computed(() => this.recentCalls().reduce((total, call) => total + call.latency_ms, 0));
  readonly invokedCount = computed(() => this.recentCalls().filter(call => call.outcome !== 'BREAKER_OPEN').length);
  readonly result = computed(() => this.noObservedCalls()
    ? {title: 'No se observaron llamadas del Gateway.', body: 'La interacción respondió, pero no se puede reconstruir un recorrido sin eventos observados.', technical: 'NO_OBSERVED_GATEWAY_CALLS'}
    : summary(this.recentCalls(), this.recoveryVerified()));
  readonly messages = STATUS_MESSAGES;
  readonly role = candidateRole;
  readonly tutorial = [
    {target: 'tour-scenarios', title: 'Elegí qué querés provocar', body: 'Cada botón prepara una situación local. Elegí uno y ejecutalo: el fake controla las respuestas, pero el Gateway decide qué modelo usar.'},
    {target: 'tour-flow', title: 'Cadena A, B y C', body: 'A es el principal. B y C son respaldos usados sólo cuando corresponde.'},
    {target: 'tour-a', title: 'Modelo principal', body: 'La solicitud siempre empieza por A cuando el Circuit Breaker está cerrado.'},
    {target: 'tour-backups', title: 'Modelos de respaldo', body: 'B y C se prueban únicamente después de un fallo recuperable.'},
    {target: 'tour-concepts', title: 'Tiempo y protección', body: 'Los modelos comparten 2.5 segundos. OPEN evita A; después de la espera, HALF_OPEN permite probarlo. Recovery verifica esa prueba y una solicitud posterior.'},
    {target: 'tour-run', title: 'Ejecutar escenario', body: 'Este botón realiza una solicitud real al llm-service.'},
    {target: 'tour-narrator', title: 'Seguí la historia', body: 'Mientras esperamos se informa la fase de la solicitud. Al llegar los datos reales, se reproduce el recorrido observado; no es un stream interno del Gateway.'},
    {target: 'tour-console', title: 'Entendé el paso a paso', body: 'La explicación interpreta sólo llamadas observadas. El botón Consola técnica real cambia a los datos crudos: proveedor, outcome, tiempo e intentos.'},
    {target: 'tour-result', title: 'Entendé cómo terminó', body: 'Revisá quién respondió y el motivo del cierre. Timeout consume el presupuesto global; EVALUATOR usa un deployment único y no recorre B/C.'},
  ] as const;
  readonly currentTour = computed(() => this.tutorial[this.tourStep()]);

  constructor() { this.refreshEnvironment(); }

  refreshEnvironment(): void { this.readEnvironment().subscribe(); }

  retry(): void {
    const action = this.error()?.retry;
    this.error.set(null);
    if (action === 'initialize') { this.initialize(); return; }
    if (action === 'run') { this.run(); return; }
    this.refreshEnvironment();
  }

  initialize(): void {
    if (this.running()) { return; }
    this.running.set(true); this.error.set(null); this.phase.set('Verificando conexiones e inicializando credenciales, deployments y candidatos…');
    this.requireEnvironment().pipe(
      switchMap(() => this.api.resetFake()), switchMap(() => this.api.bootstrap()), finalize(() => this.running.set(false)),
    ).subscribe({next: () => { this.initialized.set(true); this.phase.set('Cadena A → B → C lista.'); this.resetVisual(); }, error: error => this.fail(error, 'initialize')});
  }

  run(): void {
    if (!this.initialized() || this.running()) { return; }
    const scenario = this.selectedScenario();
    this.running.set(true); this.error.set(null); this.timeline.set([]); this.recoverySeconds.set(null); this.preparation.set(null); this.recoveryVerified.set(false); this.recentCalls.set([]); this.noObservedCalls.set(false); this.resetVisual();
    this.phase.set('Verificando conexiones y configurando escenario controlado…');
    this.requireEnvironment().pipe(
      switchMap(() => this.prepareScenario(scenario)),
      switchMap(() => scenario.evaluator ? this.executeEvaluatorRequest() : scenario.recovery ? this.runRecovery(scenario) : this.executeTutorRequest({present: true})),
      finalize(() => this.running.set(false)),
    ).subscribe({error: error => this.fail(error, 'run')});
  }

  private prepareScenario(scenario: Scenario): Observable<unknown> {
    return this.api.resetFake().pipe(
      switchMap(() => this.api.configureFake(scenario.programs)),
      switchMap(() => scenario.primeFailures ? this.prepareBreaker(scenario.primeFailures) : of(undefined)),
    );
  }

  private prepareBreaker(failures: number): Observable<unknown> {
    this.phase.set(`Preparando Circuit Breaker: provocando ${failures} fallos reales de A…`);
    return from(Array.from({length: failures}, (_, index) => index + 1)).pipe(
      concatMap(index => {
        this.preparation.set(`Preparación del breaker: fallo ${index} de ${failures}. Estas llamadas no forman parte de la solicitud demostrada.`);
        return this.executeTutorRequest({present: false});
      }),
      last(),
      tap(() => this.preparation.set(`Breaker preparado con ${failures} fallos. La siguiente llamada es la solicitud demostrada.`)),
    );
  }

  private runRecovery(scenario: Scenario): Observable<unknown> {
    this.phase.set('Breaker abierto: esperando la ventana configurada para probar A.');
    this.preparation.set('Los fallos que abrieron el breaker fueron preparación; ahora comienza la recuperación demostrada.');
    return this.api.configureFake({...scenario.programs, 'demo-a': {mode: 'success'}}).pipe(
      switchMap(() => this.waitForRecoveryWindow()),
      switchMap(() => this.probeRecovery(LOCAL_DEMO_BREAKER.maxRecoveryProbeAttempts, [])),
      switchMap(probeCalls => this.executeTutorRequest({present: false}).pipe(map(verificationCalls => [...probeCalls, ...verificationCalls]))),
      tap(calls => {
        const recovered = calls.filter(call => call.provider === 'demo-a' && call.outcome === 'OK').length >= 2;
        if (!recovered) { throw new Error('RECOVERY_VERIFICATION_FAILED'); }
        this.recoveryVerified.set(true);
      }),
      switchMap(calls => this.replayCalls(calls, true)),
      finalize(() => this.recoverySeconds.set(null)),
    );
  }

  private waitForRecoveryWindow(): Observable<unknown> {
    const seconds = LOCAL_DEMO_BREAKER.openWaitSeconds;
    this.recoverySeconds.set(seconds);
    this.candidates.update(items => items.map((item, index) => index === 0 ? {...item, status: 'RECOVERING', detail: 'HALF_OPEN probe pendiente'} : item));
    return timer(0, 1000).pipe(
      take(seconds + 1), tap(tick => this.recoverySeconds.set(Math.max(seconds - tick, 0))), last(),
      switchMap(() => timer(LOCAL_DEMO_BREAKER.recoverySafetyMarginMs)),
      tap(() => this.phase.set('Comprobando si A volvió a estar disponible: HALF_OPEN probe real…')),
    );
  }

  private probeRecovery(remaining: number, observed: GatewayCall[]): Observable<GatewayCall[]> {
    return this.executeTutorRequest({present: false, recoveryProbe: true}).pipe(
      switchMap(calls => {
        const all = [...observed, ...calls];
        if (!calls.some(call => call.outcome === 'BREAKER_OPEN')) { return of(all); }
        if (remaining <= 1) { return throwError(() => new Error('RECOVERY_STILL_OPEN')); }
        this.phase.set('A todavía está OPEN; esperando un margen acotado antes de repetir el probe.');
        this.preparation.set(`Probe de recuperación aún OPEN. Reintento controlado (${LOCAL_DEMO_BREAKER.maxRecoveryProbeAttempts - remaining + 1}/${LOCAL_DEMO_BREAKER.maxRecoveryProbeAttempts}).`);
        return timer(LOCAL_DEMO_BREAKER.recoveryProbeRetryDelayMs).pipe(switchMap(() => this.probeRecovery(remaining - 1, all)));
      }),
    );
  }

  private executeTutorRequest(mode: RequestMode): Observable<GatewayCall[]> {
    if (mode.recoveryProbe) {
      this.candidates.update(items => items.map((item, index) => index === 0 ? {...item, status: 'RECOVERING', detail: 'HALF_OPEN probe'} : item));
    }
    return this.api.calls().pipe(
      switchMap(before => this.api.tutorInteraction().pipe(switchMap(() => this.waitForTutorCalls(before)))),
      switchMap(calls => {
        if (!mode.present) { return of(calls); }
        if (!calls.length) { this.applyNoObservedCalls(); return of(calls); }
        return this.replayCalls(calls, mode.recoveryProbe ?? false).pipe(map(() => calls));
      }),
    );
  }

  private waitForTutorCalls(before: GatewayCall[]): Observable<GatewayCall[]> {
    return timer(100, 250).pipe(
      take(8), switchMap(() => this.api.calls()),
      map(calls => callsAddedSince(before, calls).filter(call => call.function === 'TUTOR' && keys.includes(call.provider as typeof keys[number]))),
      filter(calls => calls.length > 0), take(1), defaultIfEmpty([]),
    );
  }

  private executeEvaluatorRequest(): Observable<unknown> {
    this.phase.set('Invocando EVALUATOR con su deployment único…');
    return this.api.calls().pipe(
      switchMap(before => this.api.evaluatorDeployments().pipe(
        map(items => items.find(item => (item.model_id ?? item.modelId) === 'demo-a')),
        switchMap(deployment => deployment ? this.observeEvaluatorResult(before, deployment.id) : throwError(() => new Error('EVALUATOR_DEPLOYMENT_NOT_FOUND'))),
      )),
    );
  }

  /** An expected evaluator provider failure may be returned as HTTP 409; only accept it when its audited call exists. */
  private observeEvaluatorResult(before: GatewayCall[], deploymentId: string): Observable<GatewayCall[]> {
    return this.api.evaluatorChat(deploymentId).pipe(
      map(() => null as unknown),
      catchError(error => of(error)),
      switchMap(postError => this.waitForEvaluatorCalls(before).pipe(
        switchMap(calls => calls.length || postError === null ? of(calls) : throwError(() => postError)),
      )),
    );
  }

  private waitForEvaluatorCalls(before: GatewayCall[]): Observable<GatewayCall[]> {
    return timer(100, 250).pipe(
      take(8), switchMap(() => this.api.calls()),
      map(calls => callsAddedSince(before, calls).filter(call => call.function === 'EVALUATOR')),
      filter(calls => calls.length > 0), take(1), defaultIfEmpty([]),
      tap(calls => {
        if (!calls.length) { this.applyNoObservedCalls(); return; }
        const call = calls[0];
        this.recentCalls.set(calls);
        this.candidates.set(baseCandidates().map((item, index) => index === 0 ? {...item, status: call.outcome === 'OK' ? 'SUCCESS' : 'FAILED', outcome: call.outcome, latencyMs: call.latency_ms} : item));
        this.timeline.set(calls.map(item => ({provider: item.provider, status: item.outcome === 'OK' ? 'SUCCESS' : 'FAILED', outcome: item.outcome, latencyMs: item.latency_ms})));
        this.phase.set('EVALUATOR ejecutado: no se observó failover hacia B/C.');
      }),
    );
  }

  private applyNoObservedCalls(): void { this.noObservedCalls.set(true); this.phase.set('La interacción respondió, pero no se observaron llamadas de Gateway a tiempo.'); }

  private applyCalls(calls: GatewayCall[]): void {
    const mapped = keys.map((key, index) => {
      const call = calls.filter(item => item.provider === key).at(-1);
      if (!call) { return {...baseCandidates()[index], status: 'IDLE' as CandidateStatus}; }
      const status: CandidateStatus = call.outcome === 'OK' ? 'SUCCESS' : call.outcome === 'BREAKER_OPEN' ? 'SKIPPED' : call.outcome === 'TIMEOUT' ? 'TIMEOUT' : 'FAILED';
      return {...baseCandidates()[index], status, latencyMs: call.latency_ms, outcome: call.outcome, detail: status === 'SKIPPED' ? 'Omitido por circuit breaker' : undefined};
    });
    this.candidates.set(mapped);
    this.timeline.set(calls.map(item => ({provider: item.provider, status: item.outcome === 'OK' ? 'SUCCESS' : item.outcome === 'BREAKER_OPEN' ? 'SKIPPED' : item.outcome === 'TIMEOUT' ? 'TIMEOUT' : 'FAILED', outcome: item.outcome, latencyMs: item.latency_ms})));
    this.recentCalls.set(calls); this.noObservedCalls.set(false); this.phase.set(summary(calls, this.recoveryVerified()).title);
    setTimeout(() => { const console = document.querySelector('.terminal'); if (console) { console.scrollTop = console.scrollHeight; } }, 0);
    this.api.usage().subscribe({error: () => undefined});
  }

  private replayCalls(calls: GatewayCall[], recoveryProbe = false): Observable<unknown> {
    if (!calls.length) { this.applyNoObservedCalls(); return of(undefined); }
    this.replaying.set(true); this.resetVisual(); this.recentCalls.set([]);
    if (recoveryProbe) { this.candidates.update(items => items.map((item, index) => index === 0 ? {...item, status: 'RECOVERING', detail: 'HALF_OPEN probe'} : item)); }
    return from(calls).pipe(
      concatMap((call, index) => {
        const isProbe = recoveryProbe && index === 0 && call.provider === 'demo-a';
        this.phase.set(call.outcome === 'BREAKER_OPEN' ? 'A fue evitado: el Gateway pasó directamente al respaldo.' : isProbe ? 'Probando recuperación de A: HALF_OPEN probe observado.' : `Recorrido observado: ${call.provider} ${call.outcome === 'OK' ? 'respondió' : 'devolvió ' + call.outcome}.`);
        if (!isProbe) { this.candidates.update(items => items.map(item => item.key === call.provider ? {...item, status: call.outcome === 'BREAKER_OPEN' ? 'SKIPPED' : 'RUNNING'} : item)); }
        return timer(window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 650).pipe(tap(() => this.applyCalls(calls.slice(0, index + 1))));
      }), last(), finalize(() => this.replaying.set(false)),
    );
  }

  openTour(): void { this.tutorialOpen.set(true); this.tourStep.set(0); setTimeout(() => this.positionTour(), 0); }
  nextTutorial(): void { this.tourStep.update(step => Math.min(step + 1, this.tutorial.length - 1)); setTimeout(() => this.positionTour(), 0); }
  previousTutorial(): void { this.tourStep.update(step => Math.max(step - 1, 0)); setTimeout(() => this.positionTour(), 0); }
  closeTour(): void { this.tutorialOpen.set(false); }
  @HostListener('window:resize') onResize(): void { if (this.tutorialOpen()) { this.positionTour(); } }
  @HostListener('document:keydown.escape') onEscape(): void { if (this.tutorialOpen()) { this.closeTour(); } }

  private readEnvironment(): Observable<Environment> {
    return forkJoin({backend: this.api.ping().pipe(catchError(() => of(false))), fake: this.api.fakeState().pipe(map(() => true), catchError(() => of(false)))}).pipe(tap(status => { this.backendReady.set(status.backend); this.fakeReady.set(status.fake); }));
  }

  private requireEnvironment(): Observable<unknown> {
    return this.readEnvironment().pipe(switchMap(status => status.backend && status.fake ? of(undefined) : throwError(() => new Error(status.backend ? 'FAKE_UNAVAILABLE' : 'BACKEND_UNAVAILABLE'))));
  }

  private positionTour(): void {
    const target = document.getElementById(this.currentTour().target);
    if (!target) { return; }
    const spotlight = spotlightGeometry(target.getBoundingClientRect(), window.innerWidth, window.innerHeight);
    this.tourRect.set(spotlight);
    const popover = document.querySelector('.tour-popover')?.getBoundingClientRect();
    this.tourPopover.set(placePopover(spotlight, {width: popover?.width ?? 310, height: popover?.height ?? 178}, {width: window.innerWidth, height: window.innerHeight}));
  }

  private resetVisual(): void { this.candidates.set(baseCandidates()); this.timeline.set([]); }
  private fail(error: unknown, retry: DemoFailure['retry']): void { this.replaying.set(false); this.error.set(this.safeFailure(error, retry)); this.phase.set('La demostración no se pudo completar.'); }

  private safeFailure(error: unknown, retry: DemoFailure['retry']): DemoFailure {
    const action = retry === 'initialize' ? 'inicializar la demo' : retry === 'health' ? 'verificar conexiones' : 'ejecutar la solicitud';
    if (error instanceof HttpErrorResponse) {
      const detail = error.status ? `HTTP ${error.status}${error.statusText ? ` · ${error.statusText}` : ''}` : 'Error de red';
      const title = error.status === 401 || error.status === 403 ? 'La identidad local no tiene permiso para esta acción.' : `No se pudo ${action}.`;
      return {title, detail, retry};
    }
    if (error instanceof Error && error.message === 'BACKEND_UNAVAILABLE') { return {title: 'El backend no está disponible.', detail: 'No se pudo conectar con llm-service.', retry: 'health'}; }
    if (error instanceof Error && error.message === 'FAKE_UNAVAILABLE') { return {title: 'El fake provider no está disponible.', detail: 'No se pudo conectar con el fake local.', retry: 'health'}; }
    if (error instanceof Error && error.message === 'RECOVERY_STILL_OPEN') { return {title: 'El proveedor todavía no entró en recuperación.', detail: 'Circuit Breaker OPEN después de los probes configurados.', retry: 'run'}; }
    if (error instanceof Error && error.message === 'RECOVERY_VERIFICATION_FAILED') { return {title: 'La recuperación no pudo verificarse.', detail: 'El probe o la verificación posterior no devolvieron SUCCESS en A.', retry: 'run'}; }
    if (error instanceof Error && error.message === 'EVALUATOR_DEPLOYMENT_NOT_FOUND') { return {title: 'No está disponible el deployment EVALUATOR de demo.', detail: 'Inicializá la demo antes de ejecutar este escenario.', retry: 'initialize'}; }
    return {title: `No se pudo ${action}.`, detail: 'Error de red o servidor. Verificá backend, proxy y fake provider.', retry};
  }
}
