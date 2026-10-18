import { signal, type WritableSignal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { PresetStore } from '../data-access/preset.store';
import type { ClonedRubricResult, PresetDimension, PresetDetail } from '../models/preset.models';
import { PresetDetailPageComponent } from './preset-detail-page.component';

const dimension = (key: string, weight: number): PresetDimension => ({
  key,
  label: `Dimensión ${key}`,
  criterion: `Criterio ${key}`,
  weight,
  anchors: {
    low: { behavior: 'Bajo', referenceScore: 20 },
    medium: { behavior: 'Medio', referenceScore: 60 },
    high: { behavior: 'Alto', referenceScore: 100 }
  }
});

const detail: PresetDetail = {
  id: 'pre-1',
  title: 'Preset de prueba',
  description: 'Descripción del preset',
  authorUserId: 'usr-1',
  authorName: 'Docente Prueba',
  visibility: 'PUBLIC',
  courseId: 'course-9',
  suggestedUserPrompt: 'Prompt sugerido',
  rubricSnapshot: { dimensions: [dimension('autonomy', 60), dimension('clarity', 40)] },
  goldenSetSnapshot: {
    cases: [
      {
        id: 'case-1',
        order: 1,
        challengeContext: 'Contexto del desafío',
        transcript: [
          { role: 'STUDENT', content: 'Ayuda por favor' },
          { role: 'TUTOR', content: 'Probá otra alternativa' }
        ],
        referenceScores: { AUTONOMY: 80 }
      }
    ]
  },
  createdAt: '2026-05-05T12:00:00Z'
};

const cloned: ClonedRubricResult = {
  id: 'rub-cloned',
  familyId: 'fam-1',
  version: 1,
  name: 'Clonada',
  state: 'DRAFT',
  revision: 1,
  rubricKind: 'COURSE_CUSTOM',
  customDimensions: []
};

interface Harness {
  selectedPreset: WritableSignal<PresetDetail | null>;
  loading: WritableSignal<boolean>;
  cloning: WritableSignal<boolean>;
  error: WritableSignal<string | null>;
  feedback: WritableSignal<string | null>;
  canClone: WritableSignal<boolean>;
  selectPreset: ReturnType<typeof vi.fn>;
  cloneToActiveCourse: ReturnType<typeof vi.fn>;
}

function build(overrides: Partial<Harness> = {}) {
  const harness: Harness = {
    selectedPreset: signal<PresetDetail | null>(null),
    loading: signal(true),
    cloning: signal(false),
    error: signal<string | null>(null),
    feedback: signal<string | null>(null),
    canClone: signal(true),
    selectPreset: vi.fn(() => Promise.resolve(detail)),
    cloneToActiveCourse: vi.fn(() => Promise.resolve(cloned)),
    ...overrides
  };

  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    imports: [PresetDetailPageComponent],
    providers: [
      provideRouter([]),
      {
        provide: PresetStore,
        useValue: {
          selectedPreset: harness.selectedPreset.asReadonly(),
          loading: harness.loading.asReadonly(),
          cloning: harness.cloning.asReadonly(),
          error: harness.error.asReadonly(),
          feedbackMessage: harness.feedback.asReadonly(),
          canClone: harness.canClone.asReadonly(),
          selectPreset: harness.selectPreset,
          cloneToActiveCourse: harness.cloneToActiveCourse
        }
      },
      {
        provide: WorkbenchContextStore,
        useValue: { mode: signal('LIVE'), courseId: signal('course-1') }
      }
    ]
  });

  const router = TestBed.inject(Router);
  const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
  const fixture = TestBed.createComponent(PresetDetailPageComponent);
  fixture.componentRef.setInput('id', 'pre-1');
  fixture.detectChanges();
  return {
    harness,
    navigate,
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function cloneButton(element: HTMLElement): HTMLButtonElement {
  const buttons = Array.from(element.querySelectorAll('generic-button')) as HTMLElement[];
  return buttons[0] as unknown as HTMLButtonElement;
}

describe('PresetDetailPageComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('selecciona el preset al iniciar y muestra carga o error', () => {
    const { harness, fixture, element } = build();
    expect(harness.selectPreset).toHaveBeenCalledWith('pre-1');
    expect(element.querySelector('generic-spinner')).not.toBeNull();

    harness.loading.set(false);
    harness.error.set('No se pudo cargar');
    fixture.detectChanges();
    expect(element.querySelector('generic-callout')?.textContent).toContain('No se pudo cargar');
  });

  it('renderiza rúbrica, golden set, feedback y clona al curso', async () => {
    const { harness, navigate, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set(detail);
    harness.feedback.set('Listo');
    harness.error.set('Error visible');
    fixture.detectChanges();

    expect(element.querySelector('.preset-detail h2')?.textContent).toContain('Preset de prueba');
    expect(element.querySelector('.description')?.textContent).toContain('Descripción del preset');
    expect(element.textContent).toContain('Docente Prueba');
    expect(element.textContent).toContain('Listo');
    expect(element.textContent).toContain('Error visible');
    expect(element.querySelectorAll('.dimensions-list generic-card')).toHaveLength(2);
    expect(element.querySelectorAll('.cases-list generic-card')).toHaveLength(1);
    expect(element.querySelector('.student-message')?.textContent).toContain('Ayuda por favor');
    expect(element.querySelector('.tutor-message')?.textContent).toContain('Probá otra alternativa');
    expect(element.querySelector('.scores dd')?.textContent).toContain('80');

    cloneButton(element).click();
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(harness.cloneToActiveCourse).toHaveBeenCalledWith('pre-1');
    expect(navigate).toHaveBeenCalledWith(['/rubrics', 'rub-cloned']);
  });

  it('muestra el estado de clonado y deshabilita la acción según canClone', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set(detail);
    harness.cloning.set(true);
    harness.canClone.set(false);
    fixture.detectChanges();

    expect(element.querySelector('.detail-header')?.textContent).toContain('Clonando...');
    expect((cloneButton(element).querySelector('button') as HTMLButtonElement).disabled).toBe(true);
  });

  it('muestra estados vacíos de dimensiones y casos y oculta el prompt sugerido', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set({
      ...detail,
      courseId: null,
      suggestedUserPrompt: null,
      rubricSnapshot: { dimensions: [] },
      goldenSetSnapshot: { cases: [] }
    });
    fixture.detectChanges();

    expect(element.querySelectorAll('.dimensions-list generic-empty-state')).toHaveLength(1);
    expect(element.querySelectorAll('.cases-list generic-empty-state')).toHaveLength(1);
    expect(element.textContent).not.toContain('Curso Asociado');
    expect(element.querySelector('.prompt-content')).toBeNull();
  });

  it('tolera snapshots incompletos y casos sin metadatos', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set({
      ...detail,
      rubricSnapshot: { dimensions: undefined },
      goldenSetSnapshot: {
        cases: [{ transcript: [{ role: 'ASSISTANT', content: 'Hola' }] }]
      }
    });
    fixture.detectChanges();

    expect(element.querySelectorAll('.dimensions-list generic-empty-state')).toHaveLength(1);
    expect(element.querySelectorAll('.cases-list generic-card')).toHaveLength(1);
    expect(element.querySelector('.case-header')?.textContent).toContain('Caso #1');
    const message = element.querySelector('.message') as HTMLElement;
    expect(message.className).not.toContain('student-message');
    expect(message.className).not.toContain('tutor-message');
    expect(element.querySelector('.scores')).toBeNull();
  });

  it('omite el bloque de golden set cuando no hay snapshot', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set({ ...detail, goldenSetSnapshot: null });
    fixture.detectChanges();

    expect(element.querySelector('.cases-list')).toBeNull();
  });

  it('no navega cuando el clonado no devuelve rúbrica', async () => {
    const { harness, navigate, fixture, element } = build({
      cloneToActiveCourse: vi.fn(() => Promise.resolve(null))
    });
    harness.loading.set(false);
    harness.selectedPreset.set(detail);
    fixture.detectChanges();

    cloneButton(element).click();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(navigate).not.toHaveBeenCalled();
  });

  it('resume en cero cuando el snapshot no declara casos', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.selectedPreset.set({ ...detail, visibility: 'COURSE', goldenSetSnapshot: {} });
    fixture.detectChanges();

    expect(element.querySelector('.detail-header generic-badge')?.textContent).toContain('COURSE');
    expect(element.textContent).toContain('0 Casos de Prueba Calibrados');
    expect(element.querySelectorAll('.cases-list generic-empty-state')).toHaveLength(1);
  });

  it('vuelve al catálogo', () => {
    const { navigate, component } = build();
    component.goBack();
    expect(navigate).toHaveBeenCalledWith(['/presets']);
  });
});
