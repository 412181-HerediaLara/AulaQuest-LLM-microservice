import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { wireCaseInterceptor } from '../../../core/http/wire-case.interceptor';
import { GatewayBudgetPolicyPanelComponent } from './gateway-budget-policy-panel.component';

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

describe('GatewayBudgetPolicyPanelComponent', () => {
  let component: GatewayBudgetPolicyPanelComponent;
  let fixture: ComponentFixture<GatewayBudgetPolicyPanelComponent>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [GatewayBudgetPolicyPanelComponent],
      providers: [provideHttpClient(withInterceptors([wireCaseInterceptor])), provideHttpClientTesting()]
    });
    fixture = TestBed.createComponent(GatewayBudgetPolicyPanelComponent);
    component = fixture.componentInstance;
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
    component.confirm();
    const request = http.expectOne((item) => item.url.endsWith('/admin/gateway/budget-policies/TUTOR'));
    expect(request.request.body).toEqual({ max_calls: 12, max_tokens: 5000, max_cost_usd: 2.123456, reason: 'Ajuste de cuota' });
    request.flush(policy({ policy_id: 'p-1', function_key: 'TUTOR', max_calls: 12, max_tokens: 5000, max_cost_usd: 2.123456, changed_by_user_id: 'u-1' }));
    expect(component.store.success()).toContain('TUTOR actualizado');
    expect(component.current('TUTOR')?.maxTokens).toBe(5000);
  });

  it('pide confirmación y muestra función, valores anteriores y nuevos antes de enviar', () => {
    component.store.load();
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies')).flush([policy()]);
    component.calls.update((value) => ({ ...value, EVALUATOR: '12' }));
    component.tokens.update((value) => ({ ...value, EVALUATOR: '5000' }));
    component.cost.update((value) => ({ ...value, EVALUATOR: '2.5' }));
    component.reason.update((value) => ({ ...value, EVALUATOR: 'Nueva cuota' }));
    component.submit('EVALUATOR');

    http.expectNone((request) => request.method === 'PUT');
    expect(component.pendingFor('EVALUATOR')).toMatchObject({ maxCalls: 12, maxTokens: 5000, maxCostUsd: 2.5, reason: 'Nueva cuota' });

    fixture.detectChanges();
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Confirmar cambio de presupuesto de EVALUATOR');
    expect(text).toContain('9 llamadas · 99 tokens · $0.5');
    expect(text).toContain('12 llamadas · 5000 tokens · $2.5');
    expect(text).toContain('Nueva cuota');
  });

  it('cancelar descarta la confirmación sin llamar al store y conserva lo escrito', () => {
    component.calls.update((value) => ({ ...value, TUTOR: '7' }));
    component.tokens.update((value) => ({ ...value, TUTOR: '700' }));
    component.cost.update((value) => ({ ...value, TUTOR: '1.5' }));
    component.reason.update((value) => ({ ...value, TUTOR: 'motivo conservado' }));
    component.submit('TUTOR');
    expect(component.pendingFor('TUTOR')).not.toBeNull();

    component.cancel();

    expect(component.pendingFor('TUTOR')).toBeNull();
    http.expectNone((request) => request.method === 'PUT');
    expect(component.calls().TUTOR).toBe('7');
    expect(component.reason().TUTOR).toBe('motivo conservado');
  });

  it('el botón Cancelar del panel no envía y Confirmar sí envía', () => {
    component.calls.update((value) => ({ ...value, TUTOR: '8' }));
    component.tokens.update((value) => ({ ...value, TUTOR: '800' }));
    component.cost.update((value) => ({ ...value, TUTOR: '3' }));
    component.reason.update((value) => ({ ...value, TUTOR: 'confirmación ui' }));
    fixture.detectChanges();

    const clickButton = (label: string): void => {
      const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
      const target = buttons.find((button) => (button.textContent ?? '').trim() === label);
      (target!.querySelector('button') ?? target!).click();
      fixture.detectChanges();
    };

    clickButton('Guardar límites de TUTOR');
    http.expectNone((request) => request.method === 'PUT');
    clickButton('Cancelar');
    expect(component.pendingFor('TUTOR')).toBeNull();
    http.expectNone((request) => request.method === 'PUT');

    clickButton('Guardar límites de TUTOR');
    clickButton('Confirmar');
    const request = http.expectOne((item) => item.url.endsWith('/admin/gateway/budget-policies/TUTOR'));
    expect(request.request.body).toEqual({ max_calls: 8, max_tokens: 800, max_cost_usd: 3, reason: 'confirmación ui' });
    request.flush(policy({ policy_id: 'p-3', function_key: 'TUTOR', max_calls: 8, max_tokens: 800, max_cost_usd: 3, changed_by_user_id: 'u-1' }));
    expect(component.store.success()).toContain('TUTOR actualizado');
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

  it('renderiza el vacío, las tarjetas sin política vigente y el historial vacío', () => {
    fixture.detectChanges();
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('No hay políticas de presupuesto configuradas.');
    expect(text).toContain('Sin política vigente.');
    expect(text).toContain('El historial está vacío.');
    expect(fixture.nativeElement.querySelectorAll('generic-card.function-card').length).toBe(2);
  });

  it('hidrata los inputs con la política vigente y muestra la versión vigente', () => {
    component.store.load();
    http.expectOne((request) => request.url.endsWith('/admin/gateway/budget-policies')).flush([
      policy({ effective_to: null }),
      policy({ policy_id: 'p-0', effective_to: '2026-09-30T00:00:00Z', changed_by_user_id: 'u-1' })
    ]);
    fixture.detectChanges();

    expect(component.calls().EVALUATOR).toBe('9');
    expect(component.tokens().EVALUATOR).toBe('99');
    expect(component.cost().EVALUATOR).toBe('0.5');
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('Vigente: 9 llamadas');
    expect(text).toContain('hasta');
    expect(text).toContain('Por u-1');
    expect(text).toContain('Por usuario no informado');
  });

  it('muestra carga, error y mensaje de validación en la plantilla', () => {
    component.store.loading.set(true);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Cargando políticas…');

    component.store.loading.set(false);
    component.store.error.set('No se pudo cargar');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('No se pudo cargar');

    component.store.error.set(null);
    component.calls.update((value) => ({ ...value, EVALUATOR: '' }));
    component.validation.update((value) => ({ ...value, EVALUATOR: 'Las llamadas deben ser un entero' }));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Las llamadas deben ser un entero');
  });

  it('actualiza campos y limpia la validación al tipear en la UI', () => {
    fixture.detectChanges();
    const inputs = fixture.nativeElement.querySelectorAll('generic-input input') as NodeListOf<HTMLInputElement>;

    inputs[0].value = '5';
    inputs[0].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    inputs[1].value = '50';
    inputs[1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    inputs[2].value = '1.25';
    inputs[2].dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const textarea = fixture.nativeElement.querySelector('generic-textarea textarea') as HTMLTextAreaElement;
    textarea.value = 'motivo ui';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    expect(component.calls().EVALUATOR).toBe('5');
    expect(component.tokens().EVALUATOR).toBe('50');
    expect(component.cost().EVALUATOR).toBe('1.25');
    expect(component.reason().EVALUATOR).toBe('motivo ui');
    expect(component.validation().EVALUATOR).toBe('');
  });

  it('muestra la etiqueta Guardando cuando la función está guardándose', () => {
    component.store.saving.set('EVALUATOR');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Guardando…');
  });

  it('envía el formulario por el botón Guardar y muestra éxito', () => {
    fixture.detectChanges();
    component.calls.update((value) => ({ ...value, TUTOR: '3' }));
    component.tokens.update((value) => ({ ...value, TUTOR: '30' }));
    component.cost.update((value) => ({ ...value, TUTOR: '0.5' }));
    component.reason.update((value) => ({ ...value, TUTOR: 'motivo' }));
    fixture.detectChanges();

    const saveButtons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    const saveTutor = saveButtons.find((button) => (button.textContent ?? '').includes('Guardar límites de TUTOR'));
    (saveTutor!.querySelector('button') ?? saveTutor!).click();
    fixture.detectChanges();

    const confirmButtons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    const confirm = confirmButtons.find((button) => (button.textContent ?? '').trim() === 'Confirmar');
    (confirm!.querySelector('button') ?? confirm!).click();

    const request = http.expectOne((item) => item.url.endsWith('/admin/gateway/budget-policies/TUTOR'));
    request.flush(policy({ policy_id: 'p-2', function_key: 'TUTOR', max_calls: 3, max_tokens: 30, max_cost_usd: 0.5, changed_by_user_id: 'u-1' }));
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Presupuesto de TUTOR actualizado.');
  });
});
