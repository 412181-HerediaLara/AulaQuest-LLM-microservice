import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { throwError } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wireCaseInterceptor } from '../../../core/http/wire-case.interceptor';
import { AdminCalibrationApiService } from './admin-calibration-api.service';
import { GatewayBudgetPolicyStore } from './gateway-budget-policy.store';

function policy(overrides: Record<string, unknown> = {}) {
  return {
    policy_id: 'p-1',
    function_key: 'EVALUATOR',
    period_kind: 'UTC_DAY',
    max_calls: 9,
    max_tokens: 99,
    max_cost_usd: 0.5,
    effective_from: '2026-10-01T00:00:00Z',
    effective_to: null,
    changed_by_user_id: null,
    reason: 'Inicial',
    ...overrides
  };
}

describe('GatewayBudgetPolicyStore', () => {
  let store: GatewayBudgetPolicyStore;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([wireCaseInterceptor])),
        provideHttpClientTesting(),
        AdminCalibrationApiService,
        GatewayBudgetPolicyStore
      ]
    });
    store = TestBed.inject(GatewayBudgetPolicyStore);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('arranca vacío y sin cargar', () => {
    expect(store.policies()).toEqual([]);
    expect(store.loading()).toBe(false);
    expect(store.isEmpty()).toBe(true);
    expect(store.historyFor('EVALUATOR')).toEqual([]);
  });

  it('carga y ordena por función y fecha descendente', () => {
    store.load();
    expect(store.loading()).toBe(true);
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies')).flush([
      policy({ policy_id: 'p-1', function_key: 'TUTOR', effective_from: '2026-10-01T00:00:00Z' }),
      policy({ policy_id: 'p-2', function_key: 'EVALUATOR', effective_from: '2026-09-01T00:00:00Z' }),
      policy({ policy_id: 'p-3', function_key: 'EVALUATOR', effective_from: '2026-10-05T00:00:00Z' })
    ]);

    expect(store.loading()).toBe(false);
    expect(store.policies().map((item) => item.policyId)).toEqual(['p-3', 'p-2', 'p-1']);
    expect(store.historyFor('EVALUATOR').map((item) => item.policyId)).toEqual(['p-3', 'p-2']);
    expect(store.isEmpty()).toBe(false);
  });

  it('reporta un error legible al fallar la carga', () => {
    store.load();
    http
      .expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies'))
      .flush({ detail: 'boom' }, { status: 500, statusText: 'Server Error' });

    expect(store.loading()).toBe(false);
    expect(store.error()).toBe('No se pudo cargar el historial de presupuestos.');
  });

  it('reemplaza la versión anterior de la misma función al actualizar', () => {
    store.update('EVALUATOR', { maxCalls: 10, maxTokens: 200, maxCostUsd: 1.25, reason: 'Ajuste' });
    expect(store.saving()).toBe('EVALUATOR');
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies/EVALUATOR')).flush(
      policy({ policy_id: 'p-new', function_key: 'EVALUATOR', max_calls: 10, max_tokens: 200, max_cost_usd: 1.25 })
    );

    expect(store.saving()).toBeNull();
    expect(store.success()).toContain('EVALUATOR actualizado');
    expect(store.historyFor('EVALUATOR')).toHaveLength(1);

    store.update('EVALUATOR', { maxCalls: 20, maxTokens: 300, maxCostUsd: 2, reason: 'Otro' });
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies/EVALUATOR')).flush(
      policy({ policy_id: 'p-new', function_key: 'EVALUATOR', max_calls: 20, max_tokens: 300, max_cost_usd: 2 })
    );
    expect(store.historyFor('EVALUATOR')).toHaveLength(1);
    expect(store.historyFor('EVALUATOR')[0].maxCalls).toBe(20);
  });

  it('ordena el historial al insertar una versión entre varias funciones y fechas', () => {
    store.load();
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies')).flush([
      policy({ policy_id: 'p-old', function_key: 'EVALUATOR', effective_from: '2026-09-01T00:00:00Z' }),
      policy({ policy_id: 'p-tutor', function_key: 'TUTOR', effective_from: '2026-09-01T00:00:00Z' })
    ]);

    store.update('EVALUATOR', { maxCalls: 10, maxTokens: 200, maxCostUsd: 1, reason: 'Nueva' });
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies/EVALUATOR')).flush(
      policy({ policy_id: 'p-new', function_key: 'EVALUATOR', effective_from: '2026-10-01T00:00:00Z' })
    );

    expect(store.policies().map((item) => item.policyId)).toEqual(['p-new', 'p-old', 'p-tutor']);
  });

  it('mapea cada código HTTP a un mensaje humano y usa el fallback genérico', () => {
    const cases: ReadonlyArray<readonly [number, string]> = [
      [400, 'El motivo del cambio'],
      [401, 'sesión venció'],
      [403, 'Se requiere ADMIN'],
      [422, 'Solo se admiten'],
      [500, 'No se pudo guardar el presupuesto.']
    ];
    for (const [status, expected] of cases) {
      store.update('EVALUATOR', { maxCalls: 1, maxTokens: 1, maxCostUsd: 1, reason: 'Cambio' });
      http
        .expectOne((request) => request.method === 'PUT')
        .flush({ detail: 'x' }, { status, statusText: 'error' });
      expect(store.error()).toContain(expected);
      expect(store.saving()).toBeNull();
    }
  });

  it('avisa cuando el backend no responde (status 0)', () => {
    store.update('TUTOR', { maxCalls: 1, maxTokens: 1, maxCostUsd: 1, reason: 'Cambio' });
    http.expectOne((request) => request.method === 'PUT').error(new ProgressEvent('error'));
    expect(store.error()).toBe('No se pudo conectar con el servidor.');
  });
});

describe('GatewayBudgetPolicyStore · errores no HTTP', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('usa el fallback cuando el error no proviene de HttpErrorResponse', () => {
    TestBed.configureTestingModule({
      providers: [
        {
          provide: AdminCalibrationApiService,
          useValue: {
            listGatewayBudgetPolicies: () => throwError(() => new Error('boom')),
            updateGatewayBudgetPolicy: () => throwError(() => new Error('boom'))
          }
        },
        GatewayBudgetPolicyStore
      ]
    });
    const isolated = TestBed.inject(GatewayBudgetPolicyStore);

    isolated.load();
    expect(isolated.error()).toBe('No se pudo cargar el historial de presupuestos.');

    isolated.update('EVALUATOR', { maxCalls: 1, maxTokens: 1, maxCostUsd: 1, reason: 'Cambio' });
    expect(isolated.error()).toBe('No se pudo guardar el presupuesto.');
  });
});

