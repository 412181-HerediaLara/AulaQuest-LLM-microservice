import { ComponentFixture, TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { FunctionAssignment, ModelDeployment } from '../models/shadow-models.models';
import { FunctionAssignmentsPanelComponent } from './function-assignments-panel.component';

function deployment(id: string, providerKey: string, modelId: string): ModelDeployment {
  return {
    id,
    providerKey,
    modelId,
    state: 'READY',
    evaluatorState: 'ACTIVE',
    calibrationTarget: false,
    createdAt: '2026-01-01T00:00:00Z'
  } as ModelDeployment;
}

function clickButton(fixture: ComponentFixture<unknown>, label: string): void {
  const buttons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
  const target = buttons.find((button) => (button.textContent ?? '').trim() === label);
  expect(target, `button "${label}" should exist`).toBeTruthy();
  (target!.querySelector('button') ?? target!).click();
}

describe('FunctionAssignmentsPanelComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  function build(
    models: readonly ModelDeployment[],
    evaluatorAssignment: FunctionAssignment | null = null,
    tutorAssignment: FunctionAssignment | null = null
  ) {
    TestBed.configureTestingModule({ imports: [FunctionAssignmentsPanelComponent] });
    const fixture = TestBed.createComponent(FunctionAssignmentsPanelComponent);
    fixture.componentRef.setInput('models', models);
    fixture.componentRef.setInput('evaluatorAssignment', evaluatorAssignment);
    fixture.componentRef.setInput('tutorAssignment', tutorAssignment);
    fixture.detectChanges();
    return fixture;
  }

  it('arma las opciones de modelo y resuelve la etiqueta del modelo asignado', () => {
    const fixture = build([deployment('dep-1', 'openai', 'gpt-4o'), deployment('dep-2', 'groq', 'llama')]);
    const component = fixture.componentInstance;

    expect(component.modelOptions()).toEqual([
      { value: 'dep-1', label: 'openai / gpt-4o' },
      { value: 'dep-2', label: 'groq / llama' }
    ]);
    expect(component.getModelLabel('dep-2')).toBe('groq / llama');
    expect(component.getModelLabel('dep-desconocido')).toBe('dep-desconocido');
    expect(component.getModelLabel(undefined)).toBe('No asignado');
  });

  it('muestra "No asignado" cuando no hay asignación y el modelo cuando sí la hay', () => {
    const fixture = build(
      [deployment('dep-1', 'openai', 'gpt-4o')],
      { modelDeploymentId: 'dep-1' },
      { modelDeploymentId: 'dep-1' }
    );
    const text = fixture.nativeElement.textContent as string;
    expect(text).toContain('openai / gpt-4o');
    expect(text).not.toContain('No asignado');
  });

  it('emite la asignación de evaluator y tutor desde la UI, y no emite sin selección', () => {
    const fixture = build([deployment('dep-1', 'openai', 'gpt-4o'), deployment('dep-2', 'groq', 'llama')]);
    const component = fixture.componentInstance;
    const saved = vi.fn();
    component.saveAssignment.subscribe(saved);

    component.onSaveEvaluator();
    component.onSaveTutor();
    expect(saved).not.toHaveBeenCalled();

    const selects = Array.from(fixture.nativeElement.querySelectorAll('generic-select select')) as HTMLSelectElement[];
    selects[0].value = 'dep-1';
    selects[0].dispatchEvent(new Event('change'));
    fixture.detectChanges();
    clickButton(fixture, 'Asignar');
    expect(saved).toHaveBeenCalledWith({ functionName: 'evaluator', deploymentId: 'dep-1' });

    saved.mockClear();
    const selectsAgain = Array.from(fixture.nativeElement.querySelectorAll('generic-select select')) as HTMLSelectElement[];
    selectsAgain[1].value = 'dep-2';
    selectsAgain[1].dispatchEvent(new Event('change'));
    fixture.detectChanges();
    const assignButtons = Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[];
    const tutorButton = assignButtons.filter((button) => (button.textContent ?? '').trim() === 'Asignar')[1];
    (tutorButton.querySelector('button') ?? tutorButton).click();
    expect(saved).toHaveBeenCalledWith({ functionName: 'tutor', deploymentId: 'dep-2' });
  });
});
