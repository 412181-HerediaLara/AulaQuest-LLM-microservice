import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationRun, StabilityGroup } from '../models/calibration.models';
import {
  SPREAD_SCALE_MAX,
  StabilityGroupsComponent,
  spreadPercent,
  spreadTone,
  toGroupView
} from './stability-groups.component';

const run = (overrides: Partial<CalibrationRun> = {}): CalibrationRun =>
  ({
    id: 'run-123456789',
    courseId: 'course-1',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state: 'PASSED',
    createdAt: '2026-10-11T00:00:00Z',
    updatedAt: '2026-10-11T00:01:00Z',
    ...overrides
  }) as CalibrationRun;

const group = (overrides: Partial<StabilityGroup> = {}): StabilityGroup => ({
  groupKey: 'group-1',
  maeSpread: 0.5,
  runs: [run()],
  ...overrides
});

function build(options: {
  groups?: readonly StabilityGroup[];
  loading?: boolean;
  error?: { detail?: string } | null;
  loadStabilityGroups?: (courseId: string) => unknown;
} = {}) {
  const loadStabilityGroups = options.loadStabilityGroups ?? vi.fn(() => of(options.groups ?? []));
  TestBed.configureTestingModule({
    providers: [
      {
        provide: CalibrationStore,
        useValue: {
          loading: signal(options.loading ?? false),
          error: signal(options.error ?? null),
          stabilityGroups: signal(options.groups ?? []),
          loadStabilityGroups
        }
      }
    ]
  });
  const fixture = TestBed.createComponent(StabilityGroupsComponent);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, loadStabilityGroups };
}

describe('spreadTone', () => {
  it('clasifica la dispersión en estable, tolerable y peligrosa', () => {
    expect(spreadTone(0)).toBe('success');
    expect(spreadTone(1)).toBe('success');
    expect(spreadTone(2)).toBe('warning');
    expect(spreadTone(2.5)).toBe('warning');
    expect(spreadTone(3)).toBe('danger');
  });
});

describe('spreadPercent', () => {
  it('escala la dispersión sobre el tope visual', () => {
    expect(spreadPercent(SPREAD_SCALE_MAX)).toBe(100);
    expect(spreadPercent(2.5)).toBe(50);
  });

  it('devuelve 0 ante valores no finitos o no positivos', () => {
    expect(spreadPercent(0)).toBe(0);
    expect(spreadPercent(-1)).toBe(0);
    expect(spreadPercent(Number.POSITIVE_INFINITY)).toBe(0);
  });

  it('nunca supera el 100 %', () => {
    expect(spreadPercent(50)).toBe(100);
  });
});

describe('toGroupView', () => {
  it('proyecta el grupo con su semáforo y porcentaje', () => {
    const view = toGroupView(group({ maeSpread: 3, runs: [run(), run({ id: 'run-2' })] }));

    expect(view.runCount).toBe(2);
    expect(view.tone).toBe('danger');
    expect(view.stable).toBe(false);
    expect(view.spreadPercent).toBe(60);
    expect(view.runs).toHaveLength(2);
  });

  it('marca como estable una dispersión baja', () => {
    expect(toGroupView(group({ maeSpread: 0.5 })).stable).toBe(true);
  });
});

describe('StabilityGroupsComponent', () => {
  it('muestra el estado vacío cuando no hay grupos', () => {
    const { element } = build({ groups: [] });

    expect(element.querySelector('generic-empty-state')?.textContent).toContain('Sin grupos de estabilidad');
    expect(element.querySelector('.wb-stability-groups__list')).toBeNull();
  });

  it('lista los grupos con su dispersión, corridas y estado', () => {
    const { element } = build({
      groups: [group({ maeSpread: 0.5, runs: [run({ state: 'PASSED' })] })]
    });

    expect(element.querySelector('.wb-stability-groups__count')?.textContent).toContain('1 grupo');
    const item = element.querySelector('.wb-stability-groups__item');
    expect(item?.getAttribute('data-tone')).toBe('success');
    expect(item?.querySelector('.wb-stability-groups__variation')?.textContent).toContain('Variación del error: 0.5 puntos');
    expect(item?.textContent).toContain('Estable');
    expect(item?.querySelector('.wb-stability-groups__run-id')?.textContent?.trim()).toBe('#run-1234');
    expect(item?.textContent).toContain('1 corridas comparables');
  });

  it('usa singular cuando la dispersión es exactamente 1', () => {
    const { element } = build({ groups: [group({ maeSpread: 1 })] });

    expect(element.querySelector('.wb-stability-groups__variation')?.textContent).toContain('1 punto');
  });

  it('marca los grupos variables y no estables con su tono', () => {
    const { element } = build({ groups: [group({ maeSpread: 3 })] });

    const item = element.querySelector('.wb-stability-groups__item');
    expect(item?.textContent).toContain('Variable');
    expect(item?.getAttribute('data-tone')).toBe('danger');
  });

  it('muestra el callout de error cuando el store informa un problema', () => {
    const { element } = build({ groups: [group()], error: { detail: 'No se pudieron cargar los grupos.' } });

    expect(element.querySelector('generic-callout')?.textContent).toContain('No se pudieron cargar los grupos.');
  });

  it('muestra un spinner mientras carga', () => {
    const { element } = build({ groups: [group()], loading: true });

    expect(element.querySelector('generic-spinner')).not.toBeNull();
  });

  it('traduce los estados conocidos y conserva los desconocidos', () => {
    const { component } = build();

    expect(component.statusLabel('QUEUED')).toBe('En cola');
    expect(component.statusLabel('RUNNING')).toBe('En ejecución');
    expect(component.statusLabel('PASSED')).toBe('Aprobada');
    expect(component.statusLabel('CANCELLED')).toBe('Cancelada');
    expect(component.statusLabel('WEIRD')).toBe('WEIRD');
  });

  it('recorta el identificador de la corrida a 8 caracteres', () => {
    const { component } = build();

    expect(component.shortId('abcdefghijkl')).toBe('abcdefgh');
  });

  it('carga los grupos de estabilidad del curso', () => {
    const { component, loadStabilityGroups } = build();

    component.load('course-1');

    expect(loadStabilityGroups).toHaveBeenCalledWith('course-1');
  });

  it('no consulta el backend sin courseId', () => {
    const { component, loadStabilityGroups } = build();

    component.load('');

    expect(loadStabilityGroups).not.toHaveBeenCalled();
  });

  it('no propaga el error de carga', () => {
    const { component } = build({
      loadStabilityGroups: vi.fn(() => throwError(() => new Error('boom')))
    });

    expect(() => component.load('course-1')).not.toThrow();
  });

  it('expone la cantidad de grupos', () => {
    const { component } = build({ groups: [group(), group({ groupKey: 'g2' })] });

    expect(component.hasGroups()).toBe(true);
    expect(component.groupCount()).toBe(2);
    expect(component.groupViews()).toHaveLength(2);
  });
});
