import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, of, throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { FailoverApiService } from '../../core/failover-api.service';
import { GatewayCall } from '../../core/models';
import { DemoPageComponent } from './demo-page.component';

const tutorCall = (outcome = 'OK'): GatewayCall => ({at: '2026-10-11T18:31:00Z', provider: 'demo-a', model: 'demo-a', function: 'TUTOR', outcome, attempts: outcome === 'BREAKER_OPEN' ? 0 : 1, latency_ms: 49});

describe('demo: ejecución resistente', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    Object.defineProperty(window, 'matchMedia', {configurable: true, value: () => ({matches: true})});
  });
  afterEach(() => { vi.useRealTimers(); TestBed.resetTestingModule(); });

  function createPage(overrides: Record<string, unknown> = {}) {
    const api = {
      ping: vi.fn(() => of(true)), fakeState: vi.fn(() => of({})), resetFake: vi.fn(() => of({})), configureFake: vi.fn(() => of({})), bootstrap: vi.fn(() => of(undefined)),
      evaluatorDeployments: vi.fn(() => of([{id: 'evaluator-a', model_id: 'demo-a'}])), evaluatorChat: vi.fn(() => of({})), tutorInteraction: vi.fn(() => of({})),
      calls: vi.fn(() => of([])), usage: vi.fn(() => of({})), ...overrides,
    };
    TestBed.configureTestingModule({providers: [{provide: FailoverApiService, useValue: api}]});
    return {page: TestBed.runInInjectionContext(() => new DemoPageComponent()), api};
  }

  it('renderiza error seguro y reintenta la acción indicada', () => {
    const {page} = createPage();
    const fixture = TestBed.createComponent(DemoPageComponent);
    fixture.componentInstance.error.set({title: 'No se pudo ejecutar la solicitud.', detail: 'HTTP 403 · Forbidden', retry: 'run'});
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('HTTP 403 · Forbidden');
    const run = vi.spyOn(fixture.componentInstance, 'run');
    fixture.componentInstance.retry();
    expect(run).toHaveBeenCalledOnce();
    expect(fixture.componentInstance.error()).toBeNull();
  });

  it('clasifica 403, 500 y red sin filtrar detalles sensibles', () => {
    const {page} = createPage();
    expect((page as any).safeFailure(new HttpErrorResponse({status: 403, statusText: 'Forbidden'}), 'run')).toMatchObject({detail: 'HTTP 403 · Forbidden'});
    expect((page as any).safeFailure(new HttpErrorResponse({status: 500, statusText: 'Internal Server Error'}), 'run')).toMatchObject({detail: 'HTTP 500 · Internal Server Error'});
    expect((page as any).safeFailure(new Error('token=secret'), 'run').detail).not.toContain('secret');
  });

  it('no confunde POST TUTOR 403, 500 o red con falta de calls', () => {
    for (const [index, error] of [new HttpErrorResponse({status: 403, statusText: 'Forbidden'}), new HttpErrorResponse({status: 500, statusText: 'Internal Server Error'}), new Error('network')].entries()) {
      if (index > 0) { TestBed.resetTestingModule(); }
      const {page} = createPage({tutorInteraction: vi.fn(() => throwError(() => error))});
      page.initialized.set(true); page.run();
      expect(page.error()).not.toBeNull();
      expect(page.noObservedCalls()).toBe(false);
    }
  });

  it('distingue una interacción aceptada sin calls observadas', async () => {
    const {page} = createPage();
    page.initialized.set(true); page.run();
    await vi.advanceTimersByTimeAsync(2200);
    expect(page.error()).toBeNull();
    expect(page.noObservedCalls()).toBe(true);
  });

  it('refresca health explícitamente sin recargar la página', () => {
    const {page, api} = createPage({ping: vi.fn(() => of(false)), fakeState: vi.fn(() => throwError(() => new Error('offline')))});
    page.refreshEnvironment();
    expect(page.backendReady()).toBe(false); expect(page.fakeReady()).toBe(false);
    api.ping.mockReturnValue(of(true)); api.fakeState.mockReturnValue(of({}));
    page.refreshEnvironment();
    expect(page.backendReady()).toBe(true); expect(page.fakeReady()).toBe(true);
  });

  it('prepara exactamente N fallos antes de una única request demostrada de breaker', async () => {
    const {page} = createPage();
    const execute = vi.spyOn(page as any, 'executeTutorRequest').mockReturnValue(of([]));
    await firstValueFrom((page as any).prepareBreaker(2));
    expect(execute).toHaveBeenCalledTimes(2);
    expect(execute).toHaveBeenNthCalledWith(1, {present: false});
    expect(execute).toHaveBeenNthCalledWith(2, {present: false});
    execute.mockClear();
    vi.spyOn(page as any, 'requireEnvironment').mockReturnValue(of(undefined));
    vi.spyOn(page as any, 'prepareScenario').mockReturnValue(of(undefined));
    page.initialized.set(true); page.selectedId.set('breaker'); page.run();
    expect(execute).toHaveBeenCalledTimes(1);
    expect(execute).toHaveBeenCalledWith({present: true});
  });

  it('usa RECOVERING durante espera y probe de HALF_OPEN', () => {
    const {page} = createPage();
    (page as any).waitForRecoveryWindow().subscribe();
    expect(page.candidates()[0].status).toBe('RECOVERING');
    expect(page.candidates()[0].detail).toContain('HALF_OPEN');
  });

  it('acota recovery si el probe sigue OPEN', async () => {
    const {page} = createPage();
    vi.spyOn(page as any, 'executeTutorRequest').mockReturnValue(of([tutorCall('BREAKER_OPEN')]));
    await expect(firstValueFrom((page as any).probeRecovery(1, []))).rejects.toThrow('RECOVERY_STILL_OPEN');
    expect((page as any).safeFailure(new Error('RECOVERY_STILL_OPEN'), 'run').title).toContain('todavía no entró');
  });

  it('recovery hace probe y verificación explícita antes de presentar el resultado', async () => {
    const {page} = createPage();
    vi.spyOn(page as any, 'waitForRecoveryWindow').mockReturnValue(of(undefined));
    const execute = vi.spyOn(page as any, 'executeTutorRequest').mockReturnValue(of([tutorCall()]));
    const replay = vi.spyOn(page as any, 'replayCalls').mockReturnValue(of(undefined));
    await firstValueFrom((page as any).runRecovery(page.scenarios.find(item => item.id === 'recovery')));
    expect(execute).toHaveBeenCalledTimes(2);
    expect(execute).toHaveBeenNthCalledWith(1, {present: false, recoveryProbe: true});
    expect(execute).toHaveBeenNthCalledWith(2, {present: false});
    expect(replay).toHaveBeenCalledWith([tutorCall(), tutorCall()], true);
    expect(page.recoveryVerified()).toBe(true);
  });

  it('EVALUATOR no invoca bootstrap ni PUT de candidatos al ejecutar', () => {
    const evaluator = {...tutorCall('PROVIDER_ERROR'), function: 'EVALUATOR'};
    const {page, api} = createPage({calls: vi.fn().mockReturnValueOnce(of([])).mockReturnValue(of([evaluator]))});
    page.initialized.set(true); page.selectedId.set('evaluator'); page.run();
    vi.advanceTimersByTime(500);
    expect(api.bootstrap).not.toHaveBeenCalled();
    expect(api.evaluatorChat).toHaveBeenCalledOnce();
    expect(api.tutorInteraction).not.toHaveBeenCalled();
  });

  it('presenta el fallo esperado de EVALUATOR sólo cuando existe su call auditada', async () => {
    const evaluator = {...tutorCall('PROVIDER_ERROR'), function: 'EVALUATOR'};
    const conflict = new HttpErrorResponse({status: 409, statusText: 'Conflict'});
    const {page} = createPage({
      calls: vi.fn().mockReturnValueOnce(of([])).mockReturnValue(of([evaluator])),
      evaluatorChat: vi.fn(() => throwError(() => conflict)),
    });
    const request = firstValueFrom((page as any).executeEvaluatorRequest());
    await vi.advanceTimersByTimeAsync(500);
    await request;
    expect(page.error()).toBeNull();
    expect(page.recentCalls()[0].function).toBe('EVALUATOR');
  });
});
