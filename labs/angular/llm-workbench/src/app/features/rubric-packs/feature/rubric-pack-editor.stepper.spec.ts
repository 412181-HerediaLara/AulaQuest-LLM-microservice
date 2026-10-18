import { Component, input, output } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter, RouterLink } from '@angular/router';
import { GenericButton, GenericCallout, GenericCard, GenericInput, GenericStepper, GenericTextarea } from '@2026-p4-fe/ui';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import type { RubricPackVersion } from '../models/rubric-pack.models';
import { RubricPackEditorComponent } from './rubric-pack-editor.component';

@Component({ selector: 'wb-rubric-pack-golden-set-step', template: '' })
class GoldenSetStepStubComponent {
  readonly packVersionId = input.required<string>();
  readonly dimensionKeys = input.required<readonly string[]>();
  readonly ready = output<{ readonly goldenSetVersionId: string }>();
}

function dimension(key: string, weight: number) {
  const anchor = { behavior: 'B', referenceScore: 50, example: 'E' };
  return { key, label: key, criterion: 'Criterio', weight, anchors: { low: anchor, medium: { ...anchor }, high: { ...anchor } } };
}

function draftPack(dimensions = [dimension('foco', 60), dimension('rigor', 40)]): RubricPackVersion {
  return { id: 'pack-1', familyId: 'family-1', version: 1, name: 'Pack', state: 'DRAFT', revision: 1, dimensions };
}

function build(pack: RubricPackVersion = draftPack()) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } },
      {
        provide: RubricPackApiService,
        useValue: {
          get: vi.fn(() => of(pack)),
          update: vi.fn(() => of(pack)),
          publish: vi.fn(() => of({ ...pack, state: 'PUBLISHED' })),
          nextVersion: vi.fn(),
          retire: vi.fn()
        }
      }
    ]
  });
  TestBed.overrideComponent(RubricPackEditorComponent, {
    set: { imports: [RouterLink, GenericButton, GenericCallout, GenericCard, GenericInput, GenericStepper, GenericTextarea, GoldenSetStepStubComponent] }
  });
  const fixture = TestBed.createComponent(RubricPackEditorComponent);
  fixture.componentRef.setInput('versionId', 'pack-1');
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('RubricPackEditorComponent · wizard', () => {
  it('el paso 1 queda incompleto si los pesos no suman 100', async () => {
    const { fixture, component } = build(draftPack([dimension('foco', 60), dimension('rigor', 30)]));
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    expect(component.isStepComplete(1)).toBe(false);
    expect(component.canAdvance()).toBe(false);
  });

  it('el paso 1 queda completo cuando los pesos suman 100 y avanza al paso 2', async () => {
    const { fixture, component } = build();
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    expect(component.isStepComplete(1)).toBe(true);
    expect(component.canAdvance()).toBe(true);

    component.next();
    expect(component.step()).toBe(2);
  });

  it('acepta una suma decimal que difiere de 100 solo por precisión flotante', async () => {
    const { fixture, component } = build(draftPack([
      dimension('a', 33.3), dimension('b', 33.3), dimension('c', 33.4)
    ]));
    fixture.detectChanges();
    await component.ngOnInit();

    expect(component.totalWeight()).toBeCloseTo(100, 10);
    expect(component.dimensionsReady()).toBe(true);
  });

  it('no deja saltar al paso 3 sin elegir un Golden Set', async () => {
    const { fixture, component } = build();
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    expect(component.canGoTo(3)).toBe(false);

    component.onGoldenSetReady({ goldenSetVersionId: 'gs-1' });

    expect(component.selectedGoldenSetId()).toBe('gs-1');
    expect(component.step()).toBe(3);
    expect(component.canGoTo(3)).toBe(true);
  });

  it('back() nunca retrocede antes del primer paso', async () => {
    const { fixture, component } = build();
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    component.back();
    expect(component.step()).toBe(1);
    expect(component.isFirstStep()).toBe(true);
  });
});
