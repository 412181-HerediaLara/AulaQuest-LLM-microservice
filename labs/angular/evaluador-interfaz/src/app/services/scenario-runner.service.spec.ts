import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it } from 'vitest';
import { AttemptClosedMessage } from '../models/evaluador.models';
import { bridgeEvent, exchangeOf, fakeApi } from '../testing/fake-api';
import { EvaluadorApiService } from './evaluador-api.service';
import { ScenarioRunnerService } from './scenario-runner.service';

describe('ScenarioRunnerService', () => {
  let api: ReturnType<typeof fakeApi>;
  let runner: ScenarioRunnerService;
  let lastPublished: AttemptClosedMessage | null;

  beforeEach(() => {
    localStorage.clear();
    api = fakeApi();
    lastPublished = null;
    api.publish.mockImplementation((message: AttemptClosedMessage) => {
      lastPublished = message;
      return of(exchangeOf(200, { offset: 1 }, 'kafka'));
    });
    TestBed.configureTestingModule({ providers: [{ provide: EvaluadorApiService, useValue: api }] });
    runner = TestBed.inject(ScenarioRunnerService);
    runner.timings = { timeoutMs: 30, everyMs: 5 };
  });

  /** El puente devuelve, para el último intento publicado, el evento que arma `make`. */
  const bridgeAnswers = (make: (m: AttemptClosedMessage) => ReturnType<typeof bridgeEvent>) =>
    api.events.mockImplementation(() =>
      of(exchangeOf(200, { events: lastPublished ? [make(lastPublished)] : [], truncated: false }, 'kafka')),
    );

  it('cierre válido: todas las comprobaciones pasan con un SCORE_CALCULATED correcto', async () => {
    bridgeAnswers(m =>
      bridgeEvent(
        'SCORE_CALCULATED',
        m.attemptId,
        {
          score: 70,
          rubricVersionId: 'r1',
          dimensions: { autonomy: 70, clarity: 70, progression: 70, compliance: 70, efficiency: 70 },
          evaluator: { provider: 'fake', model: 'fake-evaluator-v1' },
        },
        { 'X-Request-Id': m.headers['X-Request-Id'], traceparent: `00-${m.traceId}-${'f'.repeat(16)}-01` },
      ),
    );

    const result = await runner.run('valido');

    expect(result.checks.filter(c => !c.ok)).toEqual([]);
    expect(api.publish).toHaveBeenCalledTimes(1);
  });

  it('chat vacío: espera SCORE_NOT_EVALUATED con NO_CHAT', async () => {
    bridgeAnswers(m => bridgeEvent('SCORE_NOT_EVALUATED', m.attemptId, { reason: 'NO_CHAT' }, { 'X-Request-Id': m.headers['X-Request-Id'] }));

    const result = await runner.run('chat-vacio');

    expect(result.checks.every(c => c.ok)).toBe(true);
    expect(lastPublished?.envelope.payload['transcript']).toEqual([]);
  });

  it('si el puente no publica (5xx), el escenario falla sin reintentar la publicación', async () => {
    api.publish.mockReturnValue(of(exchangeOf(503, 'caído', 'kafka')));

    const result = await runner.run('chat-mixto');

    expect(result.checks[0]).toEqual({ label: 'HTTP 200 (llegó 503)', ok: false });
    expect(api.publish).toHaveBeenCalledTimes(1);
    expect(api.events).not.toHaveBeenCalled();
  });

  it('sin respuesta del evaluador a tiempo, el resultado no es concluyente', async () => {
    const result = await runner.run('chat-mixto');

    expect(result.checks.find(c => c.label.startsWith('llegó SCORE_CALCULATED'))?.ok).toBe(false);
  });

  it('evaluador caído sin credencial fake activa: falla explicando por qué y no toca nada', async () => {
    const result = await runner.run('caido');

    expect(result.checks).toEqual([{ label: 'hay una credencial fake activa', ok: false }]);
    expect(api.createDeployment).not.toHaveBeenCalled();
    expect(api.assignEvaluator).not.toHaveBeenCalled();
  });

  it('evaluador caído: siempre restaura la asignación original y archiva el temporal', async () => {
    api.providerCredentials.mockReturnValue(of(exchangeOf(200, { items: [{ id: 'c1', provider_key: 'fake', state: 'ACTIVE' }] })));
    api.createDeployment.mockReturnValue(of(exchangeOf(200, { id: 'tmp' })));
    let assigned = 'orig';
    api.assignEvaluator.mockImplementation((id: string) => ((assigned = id), of(exchangeOf(200, {}))));
    api.evaluatorAssignment.mockImplementation(() => of(exchangeOf(200, { model_deployment_id: assigned })));
    bridgeAnswers(m => bridgeEvent('SCORE_DEFERRED', m.attemptId, { reason: 'INVALID_MODEL_RESPONSE', retryFrom: 'x' }, { 'X-Request-Id': m.headers['X-Request-Id'] }));

    const result = await runner.run('caido');

    expect(result.checks.every(c => c.ok)).toBe(true);
    expect(assigned).toBe('orig');
    expect(api.archiveEvaluatorModel).toHaveBeenCalledWith('tmp');
    expect(Object.keys(localStorage).filter(k => k.startsWith('evaluador-demo-restore:'))).toEqual([]);
  });

  it('CA4: la marca de recuperación guarda solo ids', async () => {
    api.providerCredentials.mockReturnValue(of(exchangeOf(200, { items: [{ id: 'c1', provider_key: 'fake', state: 'ACTIVE' }] })));
    api.createDeployment.mockReturnValue(of(exchangeOf(0, null)));
    const saved: string[] = [];
    const original = Storage.prototype.setItem;
    Storage.prototype.setItem = function (key: string, value: string) {
      saved.push(value);
      return original.call(this, key, value);
    };
    try {
      await runner.run('caido');
    } finally {
      Storage.prototype.setItem = original;
    }

    const mark = JSON.parse(saved.find(v => v.includes('runId')) ?? '{}');
    expect(Object.keys(mark).sort()).toEqual(['at', 'depId', 'original', 'runId', 'slot', 'tab', 'v']);
  });

  it('un escenario desconocido falla de forma controlada', async () => {
    expect((await runner.run('no-existe')).checks[0].ok).toBe(false);
  });

  it('sin marcas pendientes no hay nada que recuperar', async () => {
    expect(await runner.recoverAssignment()).toBeNull();
  });
});
