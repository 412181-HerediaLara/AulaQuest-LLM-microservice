import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { RubricPackApiService } from '../../rubric-packs/data-access/rubric-pack-api.service';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import { ShadowModelsApiService } from '../../shadow-models/data-access/shadow-models-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { SubcalibrationStore } from '../data-access/subcalibration-store';
import { CalibrationWizardComponent } from './calibration-wizard.component';

function build() {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { isLive: () => true } },
      { provide: CalibrationStore, useValue: { loading: signal(false), error: signal(null) } },
      {
        provide: SubcalibrationStore,
        useValue: { loading: signal(false), saving: signal(false), error: signal(null), savedAt: signal(null), selection: signal(null), load: vi.fn(), save: vi.fn() }
      },
      {
        provide: RubricApiService,
        useValue: {
          listRubrics: vi.fn(() => of([{ id: 'rub-1', familyId: 'f', version: 1, name: 'Normal', state: 'PUBLISHED', revision: 1 }])),
          getRubricDetail: vi.fn((_course: string, id: string) =>
            of({ id, dimensions: [{ key: 'AUTONOMY', weight: 30 }, { key: 'CLARITY', weight: 25 }] })
          )
        }
      },
      {
        provide: GoldenSetApiService,
        useValue: {
          listGoldenSets: vi.fn(() => of([{ id: 'gs-1', familyId: 'g', name: 'Set', version: 1, state: 'PUBLISHED', cases: [{ id: 'c1', order: 0 }] }])),
          getGoldenSetDetail: vi.fn(() => of({ cases: [] }))
        }
      },
      { provide: EvaluatorSkillApiService, useValue: { getCatalog: vi.fn(() => of([])), estimateContext: vi.fn(() => of({ model: 'gpt-4o', estimatedTokens: 0, limitTokens: 8192, components: {}, exactTokenizer: true, withinLimit: true })) } },
      { provide: ShadowModelsApiService, useValue: { getCalibrationTarget: vi.fn(() => of({ modelId: 'gpt-4o' })) } },
      { provide: RubricPackApiService, useValue: { list: vi.fn(() => of([])), get: vi.fn(() => of({})) } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationWizardComponent);
  fixture.componentRef.setInput('courseId', 'course-1');
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('CalibrationWizardComponent · pasos y opciones', () => {
  it('mapea los pasos al GenericStepper y bloquea los pasos incompletos', () => {
    const { fixture, element } = build();
    const wizard = fixture.componentInstance;
    expect(element.querySelector('generic-stepper')).not.toBeNull();
    expect(wizard.steps.map(({ id, label }) => ({ id, label }))).toEqual([
      { id: '1', label: 'Rúbrica' }, { id: '2', label: 'Golden Set' },
      { id: '3', label: 'Skills' }, { id: '4', label: 'Revisión' }
    ]);
    expect(wizard.stepItems().map(({ locked }) => locked)).toEqual([false, true, true, true]);
    wizard.selectedRubricId.set('rub-1');
    wizard.step.set(3);
    fixture.detectChanges();
    expect(wizard.stepItems().map(({ locked }) => locked)).toEqual([false, false, false, false]);
  });

  it('conserva el paso activo al usar el índice base cero del kit', () => {
    const { fixture, element } = build();
    fixture.componentInstance.step.set(2);
    fixture.detectChanges();
    expect(element.querySelector('generic-stepper')).not.toBeNull();
    expect(fixture.componentInstance.step()).toBe(2);
  });

  it('muestra qué pesa cada rúbrica y el estado en español', () => {
    const { fixture, element } = build();
    fixture.detectChanges();

    const option = element.querySelector('.tpi-radio');
    expect(option?.textContent).toContain('Publicada');
    expect(option?.textContent).not.toContain('PUBLISHED');
    expect(option?.textContent).toContain('Autonomía 30 % · Claridad 25 %');
  });

  it('muestra cuántos casos tiene cada Golden Set', () => {
    const { fixture, element } = build();
    fixture.componentInstance.step.set(2);
    fixture.componentInstance.selectedRubricId.set('rub-1');
    fixture.detectChanges();

    expect(element.querySelector('.tpi-radio')?.textContent).toContain('1 caso');
    expect(element.querySelector('.tpi-radio')?.textContent).not.toContain('1 casos');
  });

  it('explica con claridad con qué modelo se evalúa', () => {
    const { element } = build();

    expect(element.querySelector('.wb-wizard__hint')?.textContent).toContain('modelo que fijaste como objetivo');
    expect(element.querySelector('.wb-wizard__hint')?.textContent).not.toContain('la UI sólo declara');
  });

  it('ofrece la gestión de rúbricas desde el paso de selección', () => {
    const { element } = build();
    const link = Array.from(element.querySelectorAll('a')).find(
      (item) => item.textContent?.trim() === 'Gestionar rúbricas'
    );

    expect(link?.getAttribute('href')).toBe('/rubrics');
    expect(element.textContent).toContain('creá una nueva versión');
  });
});
