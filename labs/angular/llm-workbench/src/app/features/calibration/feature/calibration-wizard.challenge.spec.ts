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

describe('CalibrationWizardComponent · subcalibración', () => {
  it('guarda el perfil del desafío y conserva la ejecución deshabilitada', async () => {
    const save = vi.fn().mockResolvedValue(true);
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: WorkbenchContextStore, useValue: { isLive: () => true } },
        { provide: CalibrationStore, useValue: { loading: signal(false), error: signal(null) } },
        {
          provide: SubcalibrationStore,
          useValue: { loading: signal(false), saving: signal(false), error: signal(null), savedAt: signal(null), selection: signal(null), load: vi.fn(), save }
        },
        {
          provide: RubricApiService,
          useValue: {
            listRubrics: () => of([{ id: 'rub-1', version: 1, name: 'Base', state: 'PUBLISHED' }]),
            getRubricDetail: () => of({ id: 'rub-1', dimensions: [] })
          }
        },
        {
          provide: GoldenSetApiService,
          useValue: {
            listGoldenSets: () => of([{ id: 'set-1', version: 1, name: 'Casos', state: 'PUBLISHED', cases: [{}, {}, {}] }]),
            getGoldenSetDetail: () => of({ cases: [] })
          }
        },
        { provide: EvaluatorSkillApiService, useValue: { getCatalog: () => of([{ skillKey: 'clarity', name: 'Claridad', isActive: true }]), getSkillVersions: () => of([{ skillVersionId: 'v1', version: 1, state: 'AVAILABLE' }]), getSkillVersionContent: () => of({ contentMarkdown: 'Skill content' }), estimateContext: () => of({ model: 'gpt-4o', estimatedTokens: 20, limitTokens: 8192, components: { skill_clarity: 20 }, exactTokenizer: true, withinLimit: true }) } },
        { provide: ShadowModelsApiService, useValue: { getCalibrationTarget: () => of({ modelId: 'gpt-4o' }) } },
        { provide: RubricPackApiService, useValue: { list: () => of([]), get: () => of({}) } }
      ]
    });
    const fixture = TestBed.createComponent(CalibrationWizardComponent);
    fixture.componentRef.setInput('courseId', 'course-1');
    fixture.componentRef.setInput('challengeId', 'challenge-1');
    fixture.componentRef.setInput('challengeTitle', 'Calculadora');
    fixture.componentRef.setInput('inheritedSelection', {
      rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1', skillKeys: ['clarity']
    });
    fixture.detectChanges();

    const wizard = fixture.componentInstance;
    await vi.waitFor(() => expect(wizard.contextEstimate()).not.toBeNull());
    expect(fixture.nativeElement.textContent).toContain('Heredada de la calibración global');
    wizard.step.set(4);
    fixture.detectChanges();
    const buttons = Array.from(fixture.nativeElement.querySelectorAll('button')) as HTMLButtonElement[];
    buttons.find((button) => button.textContent?.trim() === 'Guardar subcalibración')?.click();

    expect(save).toHaveBeenCalledWith('course-1', 'challenge-1', {
      rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1', skillKeys: ['clarity']
    });
    const start = buttons.find((button) => button.textContent?.trim() === 'Iniciar calibración');
    expect(start?.disabled).toBe(true);
  });
});
