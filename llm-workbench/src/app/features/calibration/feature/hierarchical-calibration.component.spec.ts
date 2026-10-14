import { Component, input, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { GenericButton } from '@2026-p4-fe/ui';
import { EMPTY, of } from 'rxjs';
import { describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import { CalibrationApiService } from '../data-access/calibration-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { HierarchicalCalibrationComponent } from './hierarchical-calibration.component';

@Component({ selector: 'wb-challenge-draft', template: '' })
class DraftStubComponent {
  readonly challengeId = input.required<string>();
  readonly challengeTitle = input.required<string>();
  readonly inheritedSelection = input.required<unknown>();
}

function build(active = true) {
  TestBed.configureTestingModule({
    providers: [
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1', mode: () => 'LIVE' } },
      { provide: EvaluatorSkillApiService, useValue: { getCatalog: () => of([{ skillKey: 'clarity', isActive: true }]) } },
      { provide: CalibrationApiService, useValue: { getCalibrationRun: () => of({ rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1' }) } },
      { provide: RubricApiService, useValue: {} },
      { provide: GoldenSetApiService, useValue: {} },
      {
        provide: CalibrationStore,
        useValue: {
          activeCalibration: signal(active ? { calibrationRunId: 'run-1' } : null),
          challenges: signal([{ id: 'challenge-1', title: 'Calculadora', status: 'PUBLISHED' }]),
          overlay: signal(null), overlayMissing: signal(true), loading: signal(false), error: signal(null),
          loadActiveCalibration: () => EMPTY, loadCourseChallenges: () => EMPTY, loadChallengeOverlay: () => EMPTY,
          createChallengeOverlay: () => EMPTY
        }
      }
    ]
  });
  TestBed.overrideComponent(HierarchicalCalibrationComponent, { set: { imports: [GenericButton, DraftStubComponent] } });
  const fixture = TestBed.createComponent(HierarchicalCalibrationComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('HierarchicalCalibrationComponent', () => {
  it('muestra el asistente al elegir un desafío y hereda el perfil global', () => {
    const { fixture, component, element } = build();
    component.selectChallenge('challenge-1');
    fixture.detectChanges();

    expect(element.querySelector('wb-challenge-draft')).not.toBeNull();
    expect(component.inheritedSelection()).toEqual({
      rubricVersionId: 'rub-1', goldenSetVersionId: 'set-1', skillKeys: ['clarity']
    });
  });

  it('mantiene la precondición de calibración global activa', () => {
    const { element } = build(false);
    expect(element.querySelector('.wb-hierarchical__blocked')).not.toBeNull();
  });
});
