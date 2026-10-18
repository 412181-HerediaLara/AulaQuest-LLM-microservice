import { Component, input } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { ChallengeDraftComponent } from './challenge-draft.component';

@Component({ selector: 'wb-calibration-wizard', template: '' })
class WizardStubComponent {
  readonly courseId = input.required<string>();
  readonly challengeId = input.required<string>();
  readonly challengeTitle = input.required<string>();
  readonly inheritedSelection = input.required<unknown>();
}

describe('ChallengeDraftComponent', () => {
  it('presenta el asistente global anclado al desafío seleccionado', () => {
    TestBed.configureTestingModule({
      providers: [{ provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } }]
    });
    TestBed.overrideComponent(ChallengeDraftComponent, {
      set: { imports: [WizardStubComponent] }
    });
    const fixture = TestBed.createComponent(ChallengeDraftComponent);
    fixture.componentRef.setInput('challengeId', 'challenge-1');
    fixture.componentRef.setInput('challengeTitle', 'Calculadora');
    fixture.componentRef.setInput('inheritedSelection', {
      rubricVersionId: 'rubric-1', goldenSetVersionId: 'golden-1', skillKeys: ['clarity']
    });
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('wb-calibration-wizard')).not.toBeNull();
  });
});
