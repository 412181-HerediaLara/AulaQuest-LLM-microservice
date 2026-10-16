import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Observable, of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationRun } from '../models/calibration.models';
import { ACCURACY_NOT_MET_CODE, RunMonitorComponent } from './run-monitor.component';

const run = (overrides: Partial<CalibrationRun> = {}): CalibrationRun =>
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

function build(options: {
  current?: CalibrationRun | null;
  canActivate?: boolean;
  loading?: boolean;
  error?: { detail?: string } | null;
  pollRun?: (...args: unknown[]) => unknown;
  loadCurrentRun?: (...args: unknown[]) => unknown;
} = {}) {
  const current = options.current === undefined ? run() : options.current;
  const loadCurrentRun = options.loadCurrentRun ?? vi.fn(() => of(current));
  const pollRun = options.pollRun ?? vi.fn(() => new Observable<CalibrationRun>(() => undefined));
  TestBed.configureTestingModule({
    providers: [
      {
        provide: CalibrationStore,
        useValue: {
          currentRun: signal(current),
          isTerminal: () => true,
          canActivate: () => options.canActivate ?? false,
          loading: signal(options.loading ?? false),
          error: signal(options.error ?? null),
          loadCurrentRun,
          pollRun
        }
      }
    ]
  });
  const fixture = TestBed.createComponent(RunMonitorComponent);
  fixture.componentRef.setInput('courseId', 'course-1');
  fixture.componentRef.setInput('runId', 'run-1');
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, loadCurrentRun, pollRun };
}

describe('RunMonitorComponent · acciones', () => {
  it('refresca el estado de la corrida bajo demanda', () => {
    const { component, loadCurrentRun } = build();

    component.refresh();

    expect(loadCurrentRun).toHaveBeenCalledWith('course-1', 'run-1');
  });

  it('no refresca sin identificadores', () => {
    const { fixture, component, loadCurrentRun } = build();
    fixture.componentRef.setInput('courseId', '');
    fixture.detectChanges();

    component.refresh();

    expect(loadCurrentRun).not.toHaveBeenCalled();
  });

  it('emite la solicitud de activación', () => {
    const { component } = build();
    const activated = vi.fn();
    component.activate.subscribe(activated);

    component.requestActivation();

    expect(activated).toHaveBeenCalledOnce();
  });

  it('refresca al pulsar "Actualizar estado"', () => {
    const { element, loadCurrentRun } = build();
    const button = Array.from(element.querySelectorAll('button')).find((b) => b.textContent?.includes('Actualizar estado'));

    (button as HTMLButtonElement).click();

    expect(loadCurrentRun).toHaveBeenCalledWith('course-1', 'run-1');
  });

  it('ofrece activar la calibración cuando la corrida aprobó', () => {
    const { element, component } = build({ current: run({ state: 'PASSED' }), canActivate: true });
    const activated = vi.fn();
    component.activate.subscribe(activated);
    const button = Array.from(element.querySelectorAll('button')).find((b) => b.textContent?.includes('Activar calibración'));

    expect(button).not.toBeUndefined();
    (button as HTMLButtonElement).click();

    expect(activated).toHaveBeenCalledOnce();
  });

  it('no ofrece activar mientras la corrida no aprobó', () => {
    const { element } = build({ current: run({ state: 'RUNNING' }), canActivate: false });

    expect(element.textContent).not.toContain('Activar calibración');
  });

  it('arranca el sondeo con los identificadores provistos', () => {
    const { pollRun } = build();

    expect(pollRun).toHaveBeenCalledWith('course-1', 'run-1', 1500);
  });

  it('no sondea sin identificadores', () => {
    const pollRun = vi.fn(() => new Observable<CalibrationRun>(() => undefined));
    TestBed.configureTestingModule({
      providers: [
        {
          provide: CalibrationStore,
          useValue: {
            currentRun: signal(null), isTerminal: () => false, canActivate: () => false,
            loading: signal(false), error: signal(null), loadCurrentRun: () => of(null), pollRun
          }
        }
      ]
    });
    const fixture = TestBed.createComponent(RunMonitorComponent);
    fixture.detectChanges();

    expect(pollRun).not.toHaveBeenCalled();
  });

  it('detiene el sondeo al destruir el componente', () => {
    const unsubscribed = vi.fn();
    const pollRun = vi.fn(() => new Observable<CalibrationRun>(() => () => unsubscribed()));
    const { fixture } = build({ pollRun });

    fixture.destroy();

    expect(unsubscribed).toHaveBeenCalledOnce();
  });

  it('muestra el aviso técnico con motivo y detalle', () => {
    const { element } = build({
      current: run({ state: 'FAILED', failureCode: 'MALFORMED_MODEL_RESPONSE', failureReason: 'Respuesta inválida', failureDetail: 'El modelo respondió en el caso 5.' })
    });

    expect(element.textContent).toContain('Respuesta inválida');
    expect(element.textContent).toContain('El modelo respondió en el caso 5.');
    expect(element.querySelector('generic-callout[title="La corrida falló"]')).not.toBeNull();
  });

  it('muestra el aviso de precisión no alcanzada con su detalle', () => {
    const { element } = build({
      current: run({ state: 'FAILED', failureCode: ACCURACY_NOT_MET_CODE, failureDetail: 'El modelo se alejó en 3 casos.' })
    });

    expect(element.querySelector('generic-callout[title="No alcanzó la precisión requerida"]')).not.toBeNull();
    expect(element.textContent).toContain('El modelo se alejó en 3 casos.');
  });

  it('muestra el problema del store', () => {
    const { element } = build({ error: { detail: 'Se perdió la conexión.' } });

    expect(element.textContent).toContain('Se perdió la conexión.');
  });

  it('muestra el spinner mientras se actualiza el estado', () => {
    const { element } = build({ loading: true });

    expect(element.querySelector('generic-spinner')).not.toBeNull();
  });
});
