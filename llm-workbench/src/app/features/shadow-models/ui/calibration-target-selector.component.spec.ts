import { ComponentFixture, TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ModelDeployment } from '../models/shadow-models.models';
import { CalibrationTargetSelectorComponent } from './calibration-target-selector.component';

function deployment(overrides: Partial<ModelDeployment> & Pick<ModelDeployment, 'id' | 'modelId'>): ModelDeployment {
  return {
    providerKey: 'openai',
    state: 'READY',
    evaluatorState: 'CANDIDATE',
    calibrationTarget: false,
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides
  } as ModelDeployment;
}

function clickButton(fixture: ComponentFixture<unknown>, label: string): void {
  const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
  const target = buttons.find((button) => (button.textContent ?? '').includes(label));
  expect(target, `button "${label}" should exist`).toBeTruthy();
  (target!.querySelector('button') ?? target!).click();
}

describe('CalibrationTargetSelectorComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  function build(models: readonly ModelDeployment[], currentTarget: ModelDeployment | null = null) {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ imports: [CalibrationTargetSelectorComponent] });
    const fixture = TestBed.createComponent(CalibrationTargetSelectorComponent);
    fixture.componentRef.setInput('models', models);
    fixture.componentRef.setInput('currentTarget', currentTarget);
    fixture.detectChanges();
    return fixture;
  }

  it('lista como candidatos los modelos CANDIDATE o marcados como objetivo, rotulando el actual', () => {
    const active = deployment({ id: 'dep-active', modelId: 'gpt-4o', evaluatorState: 'ACTIVE', calibrationTarget: true });
    const candidate = deployment({ id: 'dep-cand', modelId: 'gpt-4o-mini' });
    const disabled = deployment({ id: 'dep-off', modelId: 'legacy', evaluatorState: 'DISABLED' });
    const fixture = build([active, candidate, disabled]);

    expect(fixture.componentInstance.candidates().map((m) => m.id)).toEqual(['dep-active', 'dep-cand']);
    expect(fixture.componentInstance.candidateOptions()).toEqual([
      { value: 'dep-active', label: 'openai / gpt-4o (ACTIVE) ★ Actual' },
      { value: 'dep-cand', label: 'openai / gpt-4o-mini (CANDIDATE)' }
    ]);
  });

  it('muestra el objetivo activo cuando existe y el estado vacío cuando no', () => {
    const active = deployment({ id: 'dep-active', modelId: 'gpt-4o', calibrationTarget: true });
    const withTarget = build([active], active);
    expect(withTarget.nativeElement.textContent).toContain('ACTIVO:');
    expect(withTarget.nativeElement.textContent).toContain('openai/gpt-4o');
    withTarget.destroy();

    const withoutTarget = build([]);
    expect(withoutTarget.nativeElement.textContent).toContain('Sin objetivo asignado');
  });

  it('emite el targetSelected al fijar el modelo elegido y no emite si no hay selección', () => {
    const fixture = build([deployment({ id: 'dep-1', modelId: 'gpt-4o' })]);
    const component = fixture.componentInstance;
    const selected = vi.fn();
    component.targetSelected.subscribe(selected);

    component.onSelectTarget();
    expect(selected).not.toHaveBeenCalled();

    const select = fixture.nativeElement.querySelector('generic-select select') as HTMLSelectElement;
    select.value = 'dep-1';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();
    expect(component.selectedModelId()).toBe('dep-1');

    clickButton(fixture, 'Fijar como Objetivo');
    expect(selected).toHaveBeenCalledWith('dep-1');
  });

  it('refleja el estado de carga en el botón y pide registrar una nueva credencial', () => {
    const fixture = build([]);
    const component = fixture.componentInstance;
    const registerRequested = vi.fn();
    component.registerRequested.subscribe(registerRequested);

    fixture.componentRef.setInput('loading', true);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Fijando...');

    clickButton(fixture, 'Registrar nueva credencial');
    expect(registerRequested).toHaveBeenCalled();
  });
});
