import { ComponentFixture, TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router } from '@angular/router';
import { signal } from '@angular/core';
import { GenericDrawer } from '@2026-p4-fe/ui';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { ShadowModelsStore } from '../data-access/shadow-models.store';
import type { ShadowRun } from '../models/shadow-models.models';
import { ShadowRunsListPageComponent } from './shadow-runs-list-page.component';

function shadowRun(overrides: Partial<ShadowRun> & Pick<ShadowRun, 'id'>): ShadowRun {
  return {
    courseId: 'course-1',
    baselineRubricVersionId: 'baseline-00000000',
    candidateRubricVersionId: 'candidate-0000',
    source: 'TUTOR_CONVERSATIONS',
    goldenSetVersionId: null,
    sampleSize: 100,
    divergenceThreshold: 10,
    state: 'COMPLETED',
    progress: 100,
    summary: null,
    failureCode: null,
    createdByUserId: 'user-1',
    createdAt: '2026-01-01T00:00:00Z',
    startedAt: '2026-01-01T00:00:01Z',
    finishedAt: '2026-01-01T00:00:05Z',
    ...overrides
  } as ShadowRun;
}

const SUMMARY: NonNullable<ShadowRun['summary']> = {
  totalCases: 10,
  comparedCases: 9,
  failedCases: 1,
  mae: 3.2,
  bias: 0.1,
  maxDivergence: 12,
  shareOverThreshold: 0.2,
  baselineMaeVsHuman: 4,
  candidateMaeVsHuman: 3.2,
  mostDivergent: [],
  recommendation: 'REVIEW'
};

describe('ShadowRunsListPageComponent', () => {
  let store: {
    shadowRuns: ReturnType<typeof signal<readonly ShadowRun[]>>;
    loading: ReturnType<typeof signal<boolean>>;
    loadShadowRuns: ReturnType<typeof vi.fn>;
    startShadowRun: ReturnType<typeof vi.fn>;
  };
  let router: { navigate: ReturnType<typeof vi.fn> };

  beforeEach(() => {
    store = {
      shadowRuns: signal<readonly ShadowRun[]>([]),
      loading: signal(false),
      loadShadowRuns: vi.fn().mockResolvedValue(undefined),
      startShadowRun: vi.fn().mockResolvedValue(shadowRun({ id: 'run-new' }))
    };
    router = { navigate: vi.fn().mockResolvedValue(true) };
    TestBed.configureTestingModule({
      imports: [ShadowRunsListPageComponent],
      providers: [
        { provide: ShadowModelsStore, useValue: store },
        { provide: WorkbenchContextStore, useValue: { courseId: signal('course-1'), mode: signal('LIVE') } },
        { provide: Router, useValue: router }
      ]
    });
  });

  afterEach(() => TestBed.resetTestingModule());

  function create(): ComponentFixture<ShadowRunsListPageComponent> {
    const fixture = TestBed.createComponent(ShadowRunsListPageComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('carga las corridas al entrar y mapea las filas', () => {
    store.shadowRuns.set([
      shadowRun({ id: 'run-1', progress: 42, summary: SUMMARY }),
      shadowRun({ id: 'run-2', state: 'FAILED', failureCode: 'NO_SAMPLES', summary: null })
    ]);
    const fixture = create();
    expect(store.loadShadowRuns).toHaveBeenCalled();

    expect(fixture.componentInstance.runRows()).toEqual([
      {
        id: 'run-1',
        state: 'COMPLETED',
        source: 'TUTOR_CONVERSATIONS',
        candidate: 'candidate-0000',
        baseline: 'baseline-00000000',
        samples: 100,
        progress: '42%',
        hasSummary: true,
        recommendation: 'REVIEW',
        mae: 3.2,
        failureCode: null
      },
      {
        id: 'run-2',
        state: 'FAILED',
        source: 'TUTOR_CONVERSATIONS',
        candidate: 'candidate-0000',
        baseline: 'baseline-00000000',
        samples: 100,
        progress: '100%',
        hasSummary: false,
        recommendation: null,
        mae: null,
        failureCode: 'NO_SAMPLES'
      }
    ]);
  });

  it('traduce los estados a tonos del kit', () => {
    const component = create().componentInstance;
    expect(component.runStateTone('COMPLETED')).toBe('success');
    expect(component.runStateTone('RUNNING')).toBe('primary');
    expect(component.runStateTone('FAILED')).toBe('danger');
    expect(component.runStateTone('QUEUED')).toBe('neutral');
  });

  it('muestra carga, vacío y tabla con resumen o motivo de fallo', () => {
    store.loading.set(true);
    const fixture = create();
    expect(fixture.nativeElement.textContent).toContain('Cargando historial de shadow runs...');

    store.loading.set(false);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('No hay ejecuciones shadow registradas para este curso.');

    store.shadowRuns.set([
      shadowRun({ id: 'run-1', summary: SUMMARY }),
      shadowRun({ id: 'run-2', state: 'FAILED', failureCode: 'NO_SAMPLES' }),
      shadowRun({ id: 'run-3', state: 'RUNNING' })
    ]);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('generic-table')).toBeTruthy();
  });

  it('abre el modal, limpia el golden set al cambiar de fuente y lanza la corrida', async () => {
    const fixture = create();
    const component = fixture.componentInstance;

    component.showStartModal.set(true);
    component.candidateRubricVersionId.set('candidate-uuid');
    component.source.set('GOLDEN_SET');
    component.goldenSetVersionId.set('golden-uuid');
    component.sampleSize.set(25);
    component.divergenceThreshold.set(7.5);
    fixture.detectChanges();

    await component.onStartShadowRun();

    expect(store.startShadowRun).toHaveBeenCalledWith({
      candidateRubricVersionId: 'candidate-uuid',
      source: 'GOLDEN_SET',
      sampleSize: 25,
      divergenceThreshold: 7.5,
      goldenSetVersionId: 'golden-uuid'
    });
    expect(component.showStartModal()).toBe(false);
    expect(component.candidateRubricVersionId()).toBe('');
    expect(component.goldenSetVersionId()).toBe('');
  });

  it('no lanza la corrida sin rubrica candidata y omite el golden set cuando la fuente no lo usa', async () => {
    const fixture = create();
    const component = fixture.componentInstance;

    await component.onStartShadowRun();
    expect(store.startShadowRun).not.toHaveBeenCalled();

    component.candidateRubricVersionId.set('candidate-uuid');
    component.source.set('TUTOR_CONVERSATIONS');
    component.goldenSetVersionId.set('golden-uuid');
    await component.onStartShadowRun();

    expect(store.startShadowRun).toHaveBeenCalledWith({
      candidateRubricVersionId: 'candidate-uuid',
      source: 'TUTOR_CONVERSATIONS',
      sampleSize: 100,
      divergenceThreshold: 10
    });
  });

  it('limpia el golden set al cambiar la fuente fuera de GOLDEN_SET desde la UI', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.showStartModal.set(true);
    component.source.set('GOLDEN_SET');
    component.goldenSetVersionId.set('golden-uuid');
    fixture.detectChanges();

    const select = fixture.nativeElement.querySelector('generic-select select') as HTMLSelectElement;
    select.value = 'TUTOR_CONVERSATIONS';
    select.dispatchEvent(new Event('change'));
    fixture.detectChanges();

    expect(component.source()).toBe('TUTOR_CONVERSATIONS');
    expect(component.goldenSetVersionId()).toBe('');
  });

  it('vuelve a la administración de modelos', () => {
    create().componentInstance.goBack();
    expect(router.navigate).toHaveBeenCalledWith(['/models']);
  });

  it('abre y cierra el modal, y edita todos los campos desde la UI', async () => {
    const fixture = create();
    const component = fixture.componentInstance;

    const backButton = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Volver a Administración')) as HTMLElement;
    (backButton.querySelector('button') ?? backButton).click();
    expect(router.navigate).toHaveBeenCalledWith(['/models']);

    const openButton = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Iniciar Corrida Shadow')) as HTMLElement;
    (openButton.querySelector('button') ?? openButton).click();
    fixture.detectChanges();
    expect(component.showStartModal()).toBe(true);

    const candidateInput = fixture.nativeElement.querySelector('input[placeholder="00000000-0000-4000-8000-000000000000"]') as HTMLInputElement;
    candidateInput.value = 'candidate-ui';
    candidateInput.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.candidateRubricVersionId()).toBe('candidate-ui');

    const numberInputs = fixture.nativeElement.querySelectorAll('generic-input input[type="number"]') as NodeListOf<HTMLInputElement>;
    numberInputs[0].value = '42';
    numberInputs[0].dispatchEvent(new Event('input'));
    numberInputs[1].value = '3.5';
    numberInputs[1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.sampleSize()).toBe(42);
    expect(component.divergenceThreshold()).toBe(3.5);

    const launch = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Lanzar Ejecución')) as HTMLElement;
    (launch.querySelector('button') ?? launch).click();
    await vi.waitFor(() => expect(store.startShadowRun).toHaveBeenCalled());

    component.showStartModal.set(true);
    fixture.detectChanges();
    const drawer = fixture.debugElement.query(By.directive(GenericDrawer)).componentInstance as GenericDrawer;
    (drawer as unknown as { open: { set(value: boolean): void } }).open.set(false);
    fixture.detectChanges();
    expect(component.showStartModal()).toBe(false);

    component.showStartModal.set(true);
    fixture.detectChanges();
    const cancel = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').trim() === 'Cancelar') as HTMLElement;
    (cancel.querySelector('button') ?? cancel).click();
    fixture.detectChanges();
    expect(component.showStartModal()).toBe(false);
  });

  it('edita el golden set y lanza con esa fuente desde la UI', async () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.showStartModal.set(true);
    component.candidateRubricVersionId.set('candidate-ui');
    component.source.set('GOLDEN_SET');
    fixture.detectChanges();

    const inputs = fixture.nativeElement.querySelectorAll('input[placeholder="00000000-0000-4000-8000-000000000000"]') as NodeListOf<HTMLInputElement>;
    inputs[1].value = 'golden-ui';
    inputs[1].dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(component.goldenSetVersionId()).toBe('golden-ui');

    const launch = (Array.from(fixture.nativeElement.querySelectorAll('generic-button')) as HTMLElement[]).find((b) => (b.textContent ?? '').includes('Lanzar Ejecución')) as HTMLElement;
    (launch.querySelector('button') ?? launch).click();
    await vi.waitFor(() => expect(store.startShadowRun).toHaveBeenCalled());
  });

  it('mapea recomendación nula cuando el resumen no la trae', () => {
    store.shadowRuns.set([
      shadowRun({ id: 'run-1', summary: { ...SUMMARY, recommendation: undefined } as unknown as ShadowRun['summary'] })
    ]);
    const fixture = create();
    expect(fixture.componentInstance.runRows()[0]['recommendation']).toBeNull();
  });
});
