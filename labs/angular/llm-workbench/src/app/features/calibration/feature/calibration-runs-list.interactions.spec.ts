import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { GenericPagination, GenericSegmented } from '@2026-p4-fe/ui';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationRun } from '../models/calibration.models';
import { CalibrationRunsListComponent } from './calibration-runs-list.component';

const run = (overrides: Partial<CalibrationRun>): CalibrationRun =>
  ({
    id: 'run-1',
    courseId: 'course-1',
    rubricVersionId: 'rubric-1',
    goldenSetVersionId: 'set-1',
    state: 'PASSED',
    createdAt: '2026-10-10T00:00:00Z',
    updatedAt: '2026-10-10T00:00:05Z',
    ...overrides
  }) as CalibrationRun;

const runs: readonly CalibrationRun[] = [
  run({ id: 'aaaaaaaa-1111' }),
  run({ id: 'run-2', rubricVersionId: 'rubric-2', goldenSetVersionId: 'set-2', state: 'FAILED' })
];

function build(options: {
  items?: readonly CalibrationRun[];
  total?: number;
  loading?: boolean;
  error?: unknown;
} = {}) {
  const loadHistory = vi.fn(() => of({ items: options.items ?? runs, totalElements: options.total ?? 50 }));
  const loadStabilityGroups = vi.fn(() => of([]));
  const errorSignal = signal(options.error ?? null);
  TestBed.configureTestingModule({
    imports: [CalibrationRunsListComponent],
    providers: [
      provideRouter([]),
      {
        provide: CalibrationStore,
        useValue: {
          loading: signal(options.loading ?? false),
          error: errorSignal,
          history: signal({ items: options.items ?? runs, totalElements: options.total ?? 50 }),
          stabilityGroups: signal([]),
          loadHistory,
          loadStabilityGroups
        }
      },
      { provide: WorkbenchContextStore, useValue: { courseId: () => 'course-1', mode: () => 'LIVE' } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationRunsListComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, loadHistory, loadStabilityGroups, errorSignal };
}

describe('CalibrationRunsListComponent · interacciones', () => {
  it('renderiza la tabla de corridas con enlaces al monitor', () => {
    const { element } = build();

    const rows = element.querySelectorAll('tbody tr');
    expect(rows).toHaveLength(2);
    expect(rows[0]?.querySelector('code')?.textContent?.trim()).toBe('aaaaaaaa…');
    const link = element.querySelector<HTMLAnchorElement>('.wb-runs-list__link');
    expect(link?.textContent).toContain('Ver monitor');
  });

  it('filtra las corridas por estado', () => {
    const { component } = build();

    component.setFilter('FAILED');

    expect(component.filteredRuns().map((run) => run.id)).toEqual(['run-2']);
    expect(component.hasFilteredRuns()).toBe(true);
  });

  it('usa el estado vacío cuando el curso no tiene corridas', () => {
    const { element } = build({ items: [] });

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin corridas');
  });

  it('usa el estado vacío cuando el filtro no tiene resultados', () => {
    const { fixture, component, element } = build();
    component.setFilter('QUEUED');
    fixture.detectChanges();

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin resultados');
  });

  it('muestra el spinner durante la carga', () => {
    const { element } = build({ loading: true });

    expect(element.querySelector('generic-spinner')).not.toBeNull();
  });

  it('recarga el historial al refrescar', () => {
    const { loadHistory, component } = build();
    const initial = loadHistory.mock.calls.length;

    component.refresh();

    expect(loadHistory.mock.calls.length).toBe(initial + 1);
  });

  it('recarga el historial al pulsar Refrescar', () => {
    const { element, loadHistory } = build();
    const initial = loadHistory.mock.calls.length;
    const button = Array.from(element.querySelectorAll('button')).find((b) => b.textContent?.includes('Refrescar'));

    (button as HTMLButtonElement).click();

    expect(loadHistory.mock.calls.length).toBe(initial + 1);
  });

  it('avanza y retrocede de página manteniendo el historial', () => {
    const { component, loadHistory } = build();
    const initial = loadHistory.mock.calls.length;

    component.nextPage();
    expect(component.page()).toBe(1);
    component.previousPage();
    expect(component.page()).toBe(0);

    expect(loadHistory.mock.calls.length).toBe(initial + 2);
  });

  it('no avanza más allá de la última página ni antes de la primera', () => {
    const { component, loadHistory } = build({ total: 10 });
    const initial = loadHistory.mock.calls.length;

    component.nextPage();
    component.previousPage();

    expect(component.page()).toBe(0);
    expect(loadHistory.mock.calls.length).toBe(initial);
  });

  it('cambia de página desde el control de paginación', () => {
    const { fixture, component } = build();
    const pager = fixture.debugElement.query(By.directive(GenericPagination)).componentInstance as GenericPagination;

    pager.go(2);
    fixture.detectChanges();

    expect(component.page()).toBe(2);
  });

  it('cambia el filtro desde el control segmentado', () => {
    const { fixture, component } = build();
    const segmented = fixture.debugElement.query(By.directive(GenericSegmented)).componentInstance as GenericSegmented;

    segmented.value.set('RUNNING');
    fixture.detectChanges();

    expect(component.filter()).toBe('RUNNING');
  });

  it('ignora un filtro que no existe', () => {
    const { component } = build();

    component.onFilterChange('INVENTADO');

    expect(component.filter()).toBe('ALL');
  });

  it('muestra y oculta el banner de error', () => {
    const { fixture, component, element, errorSignal } = build();
    errorSignal.set({ status: 500, detail: 'No se pudo cargar el historial.' });
    fixture.detectChanges();

    expect(element.querySelector('wb-problem-banner')).not.toBeNull();

    component.dismissError();
    fixture.detectChanges();

    expect(element.querySelector('wb-problem-banner')).toBeNull();
  });

  it('abrevia los identificadores largos y conserva los cortos', () => {
    const { component } = build();

    expect(component.shortId('abcdefghijkl')).toBe('abcdefgh…');
    expect(component.shortId('corto')).toBe('corto');
  });

  it('construye el enlace al monitor de la corrida', () => {
    const { component } = build();

    expect(component.runMonitorLink(runs[0] as CalibrationRun)).toEqual([
      '/calibration', 'courses', 'course-1', 'runs', 'aaaaaaaa-1111'
    ]);
  });

  it('cancela las suscripciones al destruir', () => {
    const { fixture, loadHistory } = build();
    const calls = loadHistory.mock.calls.length;

    fixture.destroy();
    loadHistory.mockClear();

    expect(calls).toBeGreaterThan(0);
    expect(loadHistory).not.toHaveBeenCalled();
  });
});
