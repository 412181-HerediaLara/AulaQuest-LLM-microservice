import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wireCaseInterceptor } from '../../../core/http/wire-case.interceptor';
import { GatewayBudgetPolicyPanelComponent } from './gateway-budget-policy-panel.component';

describe('GatewayBudgetPolicyPanelComponent', () => {
  let component: GatewayBudgetPolicyPanelComponent;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [GatewayBudgetPolicyPanelComponent],
      providers: [provideHttpClient(withInterceptors([wireCaseInterceptor])), provideHttpClientTesting()]
    });
    component = TestBed.createComponent(GatewayBudgetPolicyPanelComponent).componentInstance;
    http = TestBed.inject(HttpTestingController);
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies')).flush([]);
  });

  afterEach(() => http.verify());

  it('blocks negative, fractional integer fields and costs with over six decimals', () => {
    component.calls.update((value) => ({ ...value, EVALUATOR: '-1' }));
    component.tokens.update((value) => ({ ...value, EVALUATOR: '1.5' }));
    component.cost.update((value) => ({ ...value, EVALUATOR: '0.1234567' }));
    component.reason.update((value) => ({ ...value, EVALUATOR: 'Ajuste' }));
    component.submit('EVALUATOR');
    expect(component.validation().EVALUATOR).toContain('entero');
    http.expectNone((request) => request.method === 'PUT');
  });

  it('sends the three limits and required reason, then exposes the new version', () => {
    component.calls.update((value) => ({ ...value, TUTOR: '12' }));
    component.tokens.update((value) => ({ ...value, TUTOR: '5000' }));
    component.cost.update((value) => ({ ...value, TUTOR: '2.123456' }));
    component.reason.update((value) => ({ ...value, TUTOR: 'Ajuste de cuota' }));
    component.submit('TUTOR');
    const request = http.expectOne((item) => item.url.endsWith('/admin/gateway/budget-policies/TUTOR'));
    expect(request.request.body).toEqual({ max_calls: 12, max_tokens: 5000, max_cost_usd: 2.123456, reason: 'Ajuste de cuota' });
    request.flush({ policy_id: 'p-1', function_key: 'TUTOR', period_kind: 'UTC_DAY', max_calls: 12, max_tokens: 5000, max_cost_usd: 2.123456, effective_from: '2026-10-02T00:00:00Z', effective_to: null, changed_by_user_id: 'u-1', reason: 'Ajuste de cuota' });
    expect(component.store.success()).toContain('TUTOR actualizado');
    expect(component.current('TUTOR')?.maxTokens).toBe(5000);
  });

  it.each([
    [400, 'motivo del cambio'],
    [401, 'sesión venció'],
    [403, 'Se requiere ADMIN'],
    [422, 'Solo se admiten']
  ] as const)('shows a clear message for HTTP %i', (status, expected) => {
    component.store.update('EVALUATOR', { maxCalls: 1, maxTokens: 1, maxCostUsd: 1, reason: 'Cambio' });
    http.expectOne((request) => request.method === 'PUT').flush({ status }, { status, statusText: 'error' });
    expect(component.store.error()).toContain(expected);
  });
});
