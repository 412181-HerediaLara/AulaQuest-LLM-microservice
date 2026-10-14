import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';

import type { CalibrationRunState } from '../../../shared/models/api.models';
import { RunTimelineComponent, formatDuration, timelineSteps } from './run-timeline.component';

interface Inputs {
  state?: CalibrationRunState | null;
  createdAt?: string | null;
  updatedAt?: string | null;
  notApproved?: boolean;
}

function build(inputs: Inputs = {}) {
  const fixture = TestBed.createComponent(RunTimelineComponent);
  if ('state' in inputs) fixture.componentRef.setInput('state', inputs.state);
  if ('createdAt' in inputs) fixture.componentRef.setInput('createdAt', inputs.createdAt);
  if ('updatedAt' in inputs) fixture.componentRef.setInput('updatedAt', inputs.updatedAt);
  if ('notApproved' in inputs) fixture.componentRef.setInput('notApproved', inputs.notApproved);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
}

describe('timelineSteps', () => {
  it('no marca ningún hito cuando no hay estado', () => {
    expect(timelineSteps(null).map((step) => step.reached)).toEqual([false, false, false]);
    expect(timelineSteps(null)[2]?.label).toBe('Resultado');
  });

  it('marca encolada como hito actual', () => {
    const steps = timelineSteps('QUEUED');

    expect(steps[0]?.current).toBe(true);
    expect(steps[0]?.reached).toBe(true);
    expect(steps[1]?.reached).toBe(false);
  });

  it('marca la ejecución como hito actual', () => {
    const steps = timelineSteps('RUNNING');

    expect(steps[1]?.current).toBe(true);
    expect(steps[0]?.reached).toBe(true);
    expect(steps[2]?.reached).toBe(false);
  });

  it('etiqueta y colorea cada desenlace', () => {
    expect(timelineSteps('PASSED')[2]).toMatchObject({ label: 'Aprobada', tone: 'success', reached: true, current: true });
    expect(timelineSteps('FAILED')[2]).toMatchObject({ label: 'Fallida', tone: 'danger' });
    expect(timelineSteps('CANCELLED')[2]).toMatchObject({ label: 'Cancelada' });
  });

  it('trata una corrida no aprobada como advertencia en el desenlace', () => {
    expect(timelineSteps('FAILED', true)[2]).toMatchObject({ label: 'No aprobada', tone: 'warning' });
  });
});

describe('formatDuration', () => {
  it('devuelve 0s ante valores no válidos o no positivos', () => {
    expect(formatDuration(Number.NaN)).toBe('0s');
    expect(formatDuration(0)).toBe('0s');
    expect(formatDuration(-100)).toBe('0s');
  });

  it('formatea segundos y minutos', () => {
    expect(formatDuration(5000)).toBe('5s');
    expect(formatDuration(65000)).toBe('1m 5s');
  });
});

describe('RunTimelineComponent', () => {
  it('mapea los hitos al stepper del kit', () => {
    const { component } = build({ state: 'PASSED' });

    expect(component.currentIndex()).toBe(2);
    expect(component.kitSteps().every((step) => step.locked)).toBe(true);
    expect(component.kitSteps()[2]?.label).toBe('Aprobada');
  });

  it('calcula la duración transcurrida', () => {
    const { component } = build({
      createdAt: '2026-10-11T00:00:00Z',
      updatedAt: '2026-10-11T00:01:05Z'
    });

    expect(component.elapsedMs()).toBe(65000);
    expect(component.elapsedLabel()).toBe('1m 5s');
  });

  it('devuelve duración cero sin fecha de creación', () => {
    const { component } = build({ createdAt: null });

    expect(component.elapsedMs()).toBe(0);
    expect(component.elapsedLabel()).toBe('0s');
  });

  it('usa la fecha de creación como actualización por defecto', () => {
    const { component } = build({ createdAt: '2026-10-11T00:00:00Z' });

    expect(component.elapsedMs()).toBe(0);
  });

  it('devuelve cero ante fechas inválidas o un rango invertido', () => {
    const invalid = build({ createdAt: 'no-es-fecha', updatedAt: '2026-10-11T00:00:00Z' });
    expect(invalid.component.elapsedMs()).toBe(0);

    const inverted = build({ createdAt: '2026-10-11T00:01:00Z', updatedAt: '2026-10-11T00:00:00Z' });
    expect(inverted.component.elapsedMs()).toBe(0);
  });

  it('renderiza el stepper, las marcas temporales y la duración', () => {
    const { element } = build({
      state: 'RUNNING',
      createdAt: '2026-10-11T00:00:00Z',
      updatedAt: '2026-10-11T00:01:05Z'
    });

    expect(element.querySelector('generic-stepper')).not.toBeNull();
    expect(element.querySelectorAll('.wb-run-timeline__meta-item')).toHaveLength(3);
    expect(element.querySelector('[data-testid="wb-run-timeline-duration"]')?.textContent?.trim()).toBe('1m 5s');
  });
});
