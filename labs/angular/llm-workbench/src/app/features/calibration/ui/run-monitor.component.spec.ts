import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { EMPTY, Observable } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationRun } from '../models/calibration.models';
import { ACCURACY_NOT_MET_CODE, RunMonitorComponent, progressPercentFor } from './run-monitor.component';

const run = (overrides: Partial<CalibrationRun>): CalibrationRun =>
  ({
    id: 'run-1',
    courseId: 'course-1',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state: 'RUNNING',
    createdAt: '2026-10-11T00:00:00Z',
    updatedAt: '2026-10-11T00:00:05Z',
    ...overrides
  }) as CalibrationRun;

function render(current: CalibrationRun): HTMLElement {
  TestBed.configureTestingModule({
    providers: [
      {
        provide: CalibrationStore,
        useValue: {
          currentRun: signal(current),
          isTerminal: () => current.state !== 'RUNNING' && current.state !== 'QUEUED',
          canActivate: () => current.state === 'PASSED',
          loading: signal(false),
          error: signal(null),
          pollRun: () => EMPTY,
          loadCurrentRun: () => EMPTY
        }
      }
    ]
  });
  const fixture = TestBed.createComponent(RunMonitorComponent);
  fixture.detectChanges();
  return fixture.nativeElement as HTMLElement;
}

describe('progressPercentFor', () => {
  it('usa el progreso real mientras la corrida avanza', () => {
    expect(progressPercentFor('RUNNING', 40)).toBe(40);
    expect(progressPercentFor('QUEUED', 0)).toBe(0);
  });

  it('cae a una estimación por estado si el backend no informa progreso', () => {
    expect(progressPercentFor('QUEUED')).toBe(15);
    expect(progressPercentFor('RUNNING', undefined)).toBe(65);
    expect(progressPercentFor('FAILED', null)).toBe(100);
    expect(progressPercentFor(null)).toBe(0);
  });

  it('una corrida aprobada siempre está completa y una fallida conserva hasta dónde llegó', () => {
    expect(progressPercentFor('PASSED', 20)).toBe(100);
    expect(progressPercentFor('FAILED', 80)).toBe(80);
  });

  it('acota el progreso al rango 0 a 100', () => {
    expect(progressPercentFor('RUNNING', 250)).toBe(100);
    expect(progressPercentFor('RUNNING', -5)).toBe(0);
  });
});

describe('RunMonitorComponent', () => {
  it('restarts polling when the route changes to another run', () => {
    const unsubscribed = vi.fn();
    const pollRun = vi.fn(() => new Observable<CalibrationRun>(() => () => unsubscribed()));
    TestBed.configureTestingModule({
      providers: [{
        provide: CalibrationStore,
        useValue: {
          currentRun: signal(run({ state: 'RUNNING' })), isTerminal: () => false,
          canActivate: () => false, loading: signal(false), error: signal(null),
          pollRun, loadCurrentRun: () => EMPTY
        }
      }]
    });
    const fixture = TestBed.createComponent(RunMonitorComponent);
    fixture.componentRef.setInput('courseId', 'course-1');
    fixture.componentRef.setInput('runId', 'run-a');
    fixture.detectChanges();
    fixture.componentRef.setInput('runId', 'run-b');
    fixture.detectChanges();

    expect(pollRun).toHaveBeenNthCalledWith(1, 'course-1', 'run-a', 1500);
    expect(pollRun).toHaveBeenNthCalledWith(2, 'course-1', 'run-b', 1500);
    expect(unsubscribed).toHaveBeenCalledOnce();
    fixture.destroy();
  });

  it('muestra el progreso real de la corrida', () => {
    const element = render(run({ state: 'RUNNING', progress: 40 }));

    expect(element.querySelector('[data-testid="wb-run-progress"]')?.textContent).toContain('40 % de los casos evaluados');
    expect(element.querySelector('[role="progressbar"]')?.getAttribute('aria-valuenow')).toBe('40');
  });

  it('presenta "no alcanzó la precisión" como resultado y no como error técnico', () => {
    const element = render(
      run({
        state: 'FAILED',
        progress: 100,
        failureCode: ACCURACY_NOT_MET_CODE,
        failureDetail: 'El modelo gpt-4o no alcanzó la precisión requerida: …'
      })
    );

    expect(element.textContent).toContain('No alcanzó la precisión requerida');
    expect(element.textContent).toContain('El modelo gpt-4o no alcanzó la precisión requerida');
    expect(element.textContent).toContain('terminó sin errores técnicos');
    expect(element.textContent).not.toContain('La corrida falló');
    expect(element.textContent).not.toContain('No existe reintento automático');
    expect(element.querySelector('generic-callout[title="No alcanzó la precisión requerida"]')).not.toBeNull();
  });

  it('mantiene el aviso de error técnico y hasta dónde llegó', () => {
    const element = render(
      run({ state: 'FAILED', progress: 80, failureCode: 'MALFORMED_MODEL_RESPONSE', failureDetail: 'El modelo respondió en el caso 5 de 5…' })
    );

    expect(element.textContent).toContain('La corrida falló');
    expect(element.textContent).toContain('El modelo respondió en el caso 5 de 5');
    expect(element.querySelector('[data-testid="wb-run-progress"]')?.textContent).toContain('80 %');
    expect(element.querySelector('generic-callout[title="La corrida falló"]')).not.toBeNull();
  });

  it('una corrida que no alcanzó la precisión se muestra como "No aprobada" en ámbar, no como "Fallida"', () => {
    const element = render(
      run({ state: 'FAILED', progress: 100, failureCode: ACCURACY_NOT_MET_CODE, failureDetail: 'x' })
    );

    const badge = element.querySelector('generic-badge');
    expect(badge?.textContent?.trim()).toBe('No aprobada');
    expect(badge?.querySelector('.tpi-badge-gold')).not.toBeNull();
    expect(element.querySelector('generic-stepper')?.textContent).toContain('No aprobada');
  });

  it('una falla técnica sigue siendo "Fallida" en rojo', () => {
    const element = render(run({ state: 'FAILED', progress: 80, failureCode: 'MALFORMED_MODEL_RESPONSE' }));

    const badge = element.querySelector('generic-badge');
    expect(badge?.textContent?.trim()).toBe('Fallida');
    expect(badge?.querySelector('.tpi-badge-danger')).not.toBeNull();
    expect(element.querySelector('generic-stepper')?.textContent).toContain('Fallida');
  });

  it('calcula la duración con el momento en que terminó la corrida', () => {
    const element = render(
      run({
        state: 'FAILED',
        createdAt: '2026-10-11T00:00:00Z',
        updatedAt: undefined,
        finishedAt: '2026-10-11T00:01:05Z',
        failureCode: ACCURACY_NOT_MET_CODE
      })
    );

    expect(element.querySelector('[data-testid="wb-run-timeline-duration"]')?.textContent?.trim()).toBe('1m 5s');
  });
});
