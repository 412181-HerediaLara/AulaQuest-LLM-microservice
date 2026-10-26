import { signal, type WritableSignal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { PresetStore } from '../data-access/preset.store';
import type { ClonedRubricResult, PresetSummary } from '../models/preset.models';
import { PresetCatalogPageComponent } from './preset-catalog-page.component';

const preset = (id: string, visibility: PresetSummary['visibility']): PresetSummary => ({
  id,
  title: `Preset ${id}`,
  authorName: 'Docente',
  visibility,
  dimensionCount: 2,
  goldenSetCaseCount: 3,
  createdAt: '2026-05-05T12:00:00Z'
});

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
  presets: WritableSignal<readonly PresetSummary[]>;
  loading: WritableSignal<boolean>;
  error: WritableSignal<string | null>;
  feedback: WritableSignal<string | null>;
  cloning: WritableSignal<boolean>;
  total: WritableSignal<number>;
  page: WritableSignal<number>;
  loadPresets: ReturnType<typeof vi.fn>;
  setSearchQuery: ReturnType<typeof vi.fn>;
  setVisibilityFilter: ReturnType<typeof vi.fn>;
  cloneToActiveCourse: ReturnType<typeof vi.fn>;
}

function build(overrides: Partial<Harness> = {}) {
  const harness: Harness = {
    presets: signal<readonly PresetSummary[]>([]),
    loading: signal(true),
    error: signal<string | null>(null),
    feedback: signal<string | null>(null),
    cloning: signal(false),
    total: signal(100),
    page: signal(0),
    loadPresets: vi.fn(() => Promise.resolve()),
    setSearchQuery: vi.fn(),
    setVisibilityFilter: vi.fn(),
    cloneToActiveCourse: vi.fn(() => Promise.resolve(cloned)),
    ...overrides
  };

  TestBed.resetTestingModule();
  TestBed.configureTestingModule({
    imports: [PresetCatalogPageComponent],
    providers: [
      provideRouter([]),
      {
        provide: PresetStore,
        useValue: {
          filteredPresets: harness.presets.asReadonly(),
          loading: harness.loading.asReadonly(),
          error: harness.error.asReadonly(),
          feedbackMessage: harness.feedback.asReadonly(),
          activeCourseId: signal('course-1').asReadonly(),
          total: harness.total.asReadonly(),
          page: harness.page.asReadonly(),
          pageSize: signal(10).asReadonly(),
          cloning: harness.cloning.asReadonly(),
          loadPresets: harness.loadPresets,
          setSearchQuery: harness.setSearchQuery,
          setVisibilityFilter: harness.setVisibilityFilter,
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
  const fixture = TestBed.createComponent(PresetCatalogPageComponent);
  fixture.detectChanges();
  return {
    harness,
    navigate,
    fixture,
    component: fixture.componentInstance,
    element: fixture.nativeElement as HTMLElement
  };
}

function buttonByText(scope: HTMLElement, text: string): HTMLElement {
  const buttons = Array.from(scope.querySelectorAll('generic-button')) as HTMLElement[];
  const button = buttons.find((item) => (item.textContent ?? '').trim() === text);
  if (!button) throw new Error(`No se encontró el botón "${text}"`);
  return button;
}

describe('PresetCatalogPageComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('carga la primera página al iniciar y muestra feedback y error', () => {
    const { harness, fixture, element } = build();
    expect(harness.loadPresets).toHaveBeenCalledWith(0);

    harness.feedback.set('Todo bien');
    harness.error.set('Algo falló');
    fixture.detectChanges();

    const callouts = Array.from(element.querySelectorAll('generic-callout')).map((item) => item.textContent);
    expect(callouts.some((text) => text?.includes('Todo bien'))).toBe(true);
    expect(callouts.some((text) => text?.includes('Algo falló'))).toBe(true);
  });

  it('alterna spinner, estado vacío y grilla de tarjetas', () => {
    const { harness, fixture, element } = build();

    expect(element.querySelector('generic-spinner')).not.toBeNull();

    harness.loading.set(false);
    fixture.detectChanges();
    expect(element.querySelector('generic-empty-state')).not.toBeNull();

    harness.presets.set([preset('a', 'PUBLIC'), preset('b', 'COURSE')]);
    fixture.detectChanges();

    expect(element.querySelectorAll('.presets-grid generic-card')).toHaveLength(2);
    expect(element.textContent).toContain('Por:');
    expect(element.querySelector('generic-pagination')).not.toBeNull();
    expect(element.textContent).toContain('2 Dimensiones');
  });

  it('busca, filtra y cambia la vista', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.presets.set([preset('a', 'PUBLIC')]);
    fixture.detectChanges();

    const search = element.querySelector('generic-search-field') as HTMLElement;
    const searchInput = search.querySelector('input') as HTMLInputElement;
    searchInput.value = 'algebra';
    searchInput.dispatchEvent(new Event('input'));
    search.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', bubbles: true }));

    expect(harness.setSearchQuery).toHaveBeenCalledWith('algebra');
    expect(harness.loadPresets).toHaveBeenCalledWith(0);

    buttonByText(element, 'Buscar').click();
    expect(harness.setSearchQuery).toHaveBeenCalledTimes(2);

    const segmentedButtons = Array.from(element.querySelectorAll('generic-segmented button')) as HTMLButtonElement[];
    const publicFilter = segmentedButtons.find((button) => button.textContent?.trim() === 'Públicos');
    publicFilter?.click();
    expect(harness.setVisibilityFilter).toHaveBeenCalledWith('PUBLIC');

    const viewButtons = Array.from(element.querySelectorAll('generic-view-toggle button')) as HTMLButtonElement[];
    viewButtons[1].click();
    fixture.detectChanges();
    expect(component(fixture).viewMode()).toBe('list');
    expect(element.querySelector('.presets-grid.list-view')).not.toBeNull();
  });

  it('navega al detalle y clona un preset a la rúbrica', async () => {
    const { harness, navigate, fixture, element } = build();
    harness.loading.set(false);
    harness.presets.set([preset('a', 'PUBLIC')]);
    fixture.detectChanges();

    buttonByText(element, 'Ver detalle').click();
    expect(navigate).toHaveBeenCalledWith(['/presets', 'a']);

    buttonByText(element, 'Clonar a mi Curso').click();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(harness.cloneToActiveCourse).toHaveBeenCalledWith('a');
    expect(navigate).toHaveBeenCalledWith(['/rubrics', 'rub-cloned']);
  });

  it('no navega cuando el clonado no devuelve resultado', async () => {
    const { harness, navigate, fixture, element } = build({
      cloneToActiveCourse: vi.fn(() => Promise.resolve(null))
    });
    harness.loading.set(false);
    harness.presets.set([preset('a', 'PRIVATE')]);
    fixture.detectChanges();

    buttonByText(element, 'Clonar a mi Curso').click();
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(navigate).not.toHaveBeenCalled();
  });

  it('cambia de página y descarta filtros inválidos', () => {
    const { harness, fixture, element } = build();
    harness.loading.set(false);
    harness.presets.set([preset('a', 'PUBLIC')]);
    fixture.detectChanges();

    const nextButton = element.querySelector('button[aria-label="Página siguiente"]') as HTMLButtonElement;
    nextButton.click();
    expect(harness.loadPresets).toHaveBeenCalledWith(1);

    element.querySelector('generic-segmented button')?.dispatchEvent(new Event('click'));
    component(fixture).onFilterChange('INVALID');
    expect(harness.setVisibilityFilter).not.toHaveBeenCalledWith('INVALID');
  });
});

function component(fixture: { componentInstance: PresetCatalogPageComponent }): PresetCatalogPageComponent {
  return fixture.componentInstance;
}
