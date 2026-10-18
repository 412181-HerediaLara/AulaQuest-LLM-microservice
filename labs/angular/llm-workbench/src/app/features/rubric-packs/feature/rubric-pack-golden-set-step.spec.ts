import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetStore } from '../../golden-sets/data-access/golden-set.store';
import type { CourseGoldenSetView, GoldenSetDetail } from '../../golden-sets/models/golden-set.models';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import { RubricPackGoldenSetStepComponent } from './rubric-pack-golden-set-step.component';

function publishedView(id: string, name: string, caseCount: number): CourseGoldenSetView {
  return {
    id,
    familyId: 'family-1',
    name,
    version: 1,
    state: 'PUBLISHED',
    cases: Array.from({ length: caseCount }, (_unused, index) => ({
      id: `${id}-case-${index}`,
      order: index,
      author: 'author-1',
      reviewState: 'DRAFT' as const
    }))
  };
}

function detailWith(id: string, scores: Record<string, number>): GoldenSetDetail {
  return {
    id,
    familyId: 'family-1',
    name: 'Golden',
    version: 1,
    state: 'PUBLISHED',
    cases: [
      { id: `${id}-case-0`, order: 0, author: 'author-1', reviewState: 'DRAFT', transcript: [], source: 'MANUAL', referenceScores: scores }
    ]
  };
}

function build(storeOverrides: Record<string, unknown> = {}, batchOverrides: Record<string, unknown> = {}) {
  const selectedDetail = signal<GoldenSetDetail | null>(null);
  const store = {
    sets: signal<readonly CourseGoldenSetView[]>([]),
    publishedSets: signal<readonly CourseGoldenSetView[]>([]),
    selectedDetail,
    loadSets: vi.fn(async () => {}),
    selectSet: vi.fn(async () => {}),
    createDraft: vi.fn(async () => publishedView('new-draft', 'Nuevo', 0)),
    addCase: vi.fn(async () => {}),
    updateCase: vi.fn(async () => {}),
    publish: vi.fn(async () => {}),
    loadDetailsBatch: vi.fn(async (ids: readonly string[]) => ids.map((id) => detailWith(id, {}))),
    ...batchOverrides,
    ...storeOverrides
  };
  TestBed.configureTestingModule({
    providers: [
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1' } },
      { provide: GoldenSetStore, useValue: store },
      { provide: RubricPackApiService, useValue: { deriveGoldenSet: vi.fn(() => of(publishedView('derived-1', 'Derivado', 3))) } }
    ]
  });
  const fixture = TestBed.createComponent(RubricPackGoldenSetStepComponent);
  fixture.componentRef.setInput('packVersionId', 'pack-1');
  fixture.componentRef.setInput('dimensionKeys', ['foco', 'rigor']);
  return { fixture, component: fixture.componentInstance, store, selectedDetail };
}

describe('RubricPackGoldenSetStepComponent', () => {
  it('caso A: emite ready de inmediato al elegir un Golden Set ya completo', async () => {
    const view = publishedView('gs-complete', 'Completo', 1);
    const { fixture, component } = build(
      { publishedSets: signal([view]) },
      { loadDetailsBatch: vi.fn(async () => [detailWith('gs-complete', { foco: 70, rigor: 80 })]) }
    );
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    const emitted = vi.fn();
    component.ready.subscribe(emitted);
    expect(component.readySets()).toHaveLength(1);

    component.selectReady(view);

    expect(emitted).toHaveBeenCalledWith({ goldenSetVersionId: 'gs-complete' });
  });

  it('caso B: deriva un Golden Set incompleto y pasa a completar casos', async () => {
    const view = publishedView('gs-incomplete', 'Incompleto', 1);
    const { fixture, component, store, selectedDetail } = build(
      { publishedSets: signal([view]) },
      { loadDetailsBatch: vi.fn(async () => [detailWith('gs-incomplete', { otraclave: 50 })]) }
    );
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    expect(component.incompleteSets()).toHaveLength(1);

    await component.deriveFrom('gs-incomplete');

    expect(store.selectSet).toHaveBeenCalledWith('derived-1');
    expect(component.mode()).toBe('complete-cases');

    selectedDetail.set(detailWith('derived-1', { foco: 70, rigor: 80 }));
    fixture.detectChanges();
    expect(component.workingCanPublish()).toBe(false);
  });

  it('caso C: crea un Golden Set nuevo cuando el curso no tiene ninguno', async () => {
    const { fixture, component, store } = build();
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    expect(component.loadedAnySets()).toBe(false);

    component.newGoldenSetName.set('Pack nuevo');
    await component.createNew();

    expect(store.createDraft).toHaveBeenCalledWith({ name: 'Pack nuevo' });
    expect(store.selectSet).toHaveBeenCalledWith('new-draft');
    expect(component.mode()).toBe('complete-cases');
  });

  it('carga de una vez los detalles de todos los Golden Sets publicados', async () => {
    const published = [publishedView('gs-1', 'Uno', 1), publishedView('gs-2', 'Dos', 1)];
    const loadDetailsBatch = vi.fn(async (ids: readonly string[]) =>
      ids.map((id) => detailWith(id, { foco: 70, rigor: 80 }))
    );
    const { fixture, component } = build(
      { publishedSets: signal(published) },
      { loadDetailsBatch }
    );
    await component.ngOnInit();
    fixture.detectChanges();
    expect(loadDetailsBatch).toHaveBeenCalledTimes(1);
    expect(loadDetailsBatch).toHaveBeenCalledWith(['gs-1', 'gs-2']);
    expect(component.readySets()).toHaveLength(2);
  });

  it('publica y emite ready cuando el borrador en progreso queda completo', async () => {
    const { fixture, component, store, selectedDetail } = build();
    fixture.detectChanges();
    await component.ngOnInit();
    fixture.detectChanges();

    component.workingVersionId.set('draft-1');
    selectedDetail.set({
      id: 'draft-1',
      familyId: 'family-1',
      name: 'Golden',
      version: 1,
      state: 'DRAFT',
      cases: [
        { id: 'c1', order: 0, author: 'a', reviewState: 'DRAFT', transcript: [], source: 'MANUAL', referenceScores: { foco: 70, rigor: 80 } },
        { id: 'c2', order: 1, author: 'a', reviewState: 'DRAFT', transcript: [], source: 'MANUAL', referenceScores: { foco: 70, rigor: 80 } },
        { id: 'c3', order: 2, author: 'a', reviewState: 'DRAFT', transcript: [], source: 'MANUAL', referenceScores: { foco: 70, rigor: 80 } }
      ]
    });
    fixture.detectChanges();
    expect(component.workingCanPublish()).toBe(true);

    const emitted = vi.fn();
    component.ready.subscribe(emitted);
    await component.publishWorking();

    expect(store.publish).toHaveBeenCalledWith('draft-1');
    expect(emitted).toHaveBeenCalledWith({ goldenSetVersionId: 'draft-1' });
  });
});
