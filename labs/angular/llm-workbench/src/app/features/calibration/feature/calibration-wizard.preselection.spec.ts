import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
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

const rubrics = [
  { id: 'rub-1', familyId: 'f', version: 1, name: 'Normal', state: 'PUBLISHED', revision: 1 },
  { id: 'rub-2', familyId: 'f', version: 2, name: 'Exigente', state: 'PUBLISHED', revision: 1 }
];
const goldenSets = [
  { id: 'gs-1', familyId: 'g', name: 'Set', version: 1, state: 'PUBLISHED', cases: [{ id: 'c1', order: 0 }] },
  { id: 'gs-2', familyId: 'g', name: 'Set', version: 2, state: 'PUBLISHED', cases: [{ id: 'c1b', order: 0 }] }
];

function build(preselected: { goldenSet?: string; rubric?: string }, skillApiOverride: Record<string, unknown> = {}) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { isLive: () => true } },
      { provide: CalibrationStore, useValue: { loading: signal(false), error: signal(null), startCalibration: vi.fn(() => throwError(() => new Error('request failed'))) } },
      {
        provide: SubcalibrationStore,
        useValue: { loading: signal(false), saving: signal(false), error: signal(null), savedAt: signal(null), selection: signal(null), load: vi.fn(), save: vi.fn() }
      },
      {
        provide: RubricApiService,
        useValue: {
          listRubrics: vi.fn(() => of(rubrics)),
          getRubricDetail: vi.fn((_course: string, id: string) =>
            of({ id, dimensions: [{ key: 'AUTONOMY', weight: 30 }, { key: 'CLARITY', weight: 25 }] })
          )
        }
      },
      {
        provide: GoldenSetApiService,
        useValue: {
          listGoldenSets: vi.fn(() => of(goldenSets)),
          getGoldenSetDetail: vi.fn(() => of({ cases: [] }))
        }
      },
      { provide: EvaluatorSkillApiService, useValue: { getCatalog: vi.fn(() => of([])), updateCourseSkills: vi.fn(() => of([])), getSkillVersions: vi.fn(() => of([])), getSkillVersionContent: vi.fn(() => of({ contentMarkdown: '' })), estimateContext: vi.fn(() => of({ model: 'gpt-4o', estimatedTokens: 0, limitTokens: 8192, components: {}, exactTokenizer: true, withinLimit: true })), ...skillApiOverride } },
      { provide: ShadowModelsApiService, useValue: { getCalibrationTarget: vi.fn(() => of({ modelId: 'gpt-4o' })) } },
      { provide: RubricPackApiService, useValue: { list: vi.fn(() => of([])), get: vi.fn(() => of({})) } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationWizardComponent);
  if (preselected.goldenSet !== undefined) {
    fixture.componentRef.setInput('goldenSet', preselected.goldenSet);
  }
  if (preselected.rubric !== undefined) {
    fixture.componentRef.setInput('rubric', preselected.rubric);
  }
  fixture.componentRef.setInput('courseId', 'course-1');
  fixture.detectChanges();
  return fixture.componentInstance;
}

describe('CalibrationWizardComponent · preselección', () => {
  it('consulta el estimador real con el modelo objetivo y bloquea hasta recibir el presupuesto', async () => {
    const estimateContext = vi.fn(() => of({ model: 'gpt-4o', estimatedTokens: 20_001, limitTokens: 16_000, components: { skill_clarity: 20_001 }, exactTokenizer: true, withinLimit: false }));
    const wizard = build({}, {
      getCatalog: vi.fn(() => of([{ skillKey: 'clarity', name: 'Claridad', description: '', tags: [], isFavorite: false }])),
      getSkillVersions: vi.fn(() => of([{ skillVersionId: 'skill-v1', version: 1, state: 'AVAILABLE' }])),
      getSkillVersionContent: vi.fn(() => of({ contentMarkdown: 'Instrucción extensa de la skill' })),
      estimateContext
    });
    const skillApi = TestBed.inject(EvaluatorSkillApiService);
    wizard.selectedRubricId.set('rub-1');
    wizard.selectedGoldenSetId.set('gs-1');
    wizard.selectedSkillIds.set(['clarity']);

    await vi.waitFor(() => expect(estimateContext).toHaveBeenCalled());

    expect(skillApi.getSkillVersionContent).toHaveBeenCalledWith('skill-v1');
    expect(estimateContext).toHaveBeenCalledWith('gpt-4o', {
      golden_set_cases: '',
      skill_clarity: 'Instrucción extensa de la skill'
    });
    expect(wizard.contextEstimate()?.limitTokens).toBe(16_000);
    expect(wizard.canStart()).toBe(false);
  });

  it('con rúbrica y Golden Set por parámetro los deja elegidos y salta a la revisión', () => {
    const wizard = build({ goldenSet: 'gs-2', rubric: 'rub-1' });

    expect(wizard.selectedGoldenSetId()).toBe('gs-2');
    expect(wizard.selectedRubricId()).toBe('rub-1');
    expect(wizard.step()).toBe(4);
  });

  it('si el Golden Set pedido no existe no elige nada ni se salta pasos', () => {
    const wizard = build({ goldenSet: 'inexistente', rubric: 'rub-1' });

    expect(wizard.selectedGoldenSetId()).toBeNull();
    expect(wizard.selectedRubricId()).toBe('rub-1');
    expect(wizard.step()).toBe(1);
  });

  it('sin parámetros el asistente empieza vacío en el primer paso', () => {
    const wizard = build({});

    expect(wizard.selectedGoldenSetId()).toBeNull();
    expect(wizard.selectedRubricId()).toBeNull();
    expect(wizard.step()).toBe(1);
  });

  it('envía una selección vacía para limpiar las skills activas antes de iniciar', async () => {
    const wizard = build({ goldenSet: 'gs-1', rubric: 'rub-1' });
    const skillApi = TestBed.inject(EvaluatorSkillApiService);
    await vi.waitFor(() => expect(wizard.contextEstimate()).not.toBeNull());

    wizard.selectedSkillIds.set([]);
    wizard.start();

    expect(skillApi.updateCourseSkills).toHaveBeenCalledWith('course-1', []);
  });

  it('genera una clave nueva al reintentar después de cambiar los skills', async () => {
    const wizard = build({ goldenSet: 'gs-1', rubric: 'rub-1' });
    const store = TestBed.inject(CalibrationStore);
    await vi.waitFor(() => expect(wizard.contextEstimate()).not.toBeNull());
    wizard.selectedSkillIds.set([]);
    wizard.start();
    const firstKey = vi.mocked(store.startCalibration).mock.calls[0]?.[2];

    wizard.selectedSkillIds.set(['changed-skill']);
    wizard.start();
    const secondKey = vi.mocked(store.startCalibration).mock.calls[1]?.[2];

    expect(secondKey).not.toBe(firstKey);
  });
});
