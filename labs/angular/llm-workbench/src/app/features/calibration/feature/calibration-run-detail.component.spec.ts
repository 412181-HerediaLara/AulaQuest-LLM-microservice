import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { EMPTY, of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { GoldenSetCorrectionService } from '../../golden-sets/data-access/golden-set-correction.service';
import type { ScoreCorrection } from '../../golden-sets/models/golden-set.models';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationMetricsResponse, CalibrationRun } from '../models/calibration.models';
import type { MetricRow } from '../ui/metrics-table.component';
import { CalibrationRunDetailComponent } from './calibration-run-detail.component';

const run = (state: CalibrationRun['state']): CalibrationRun =>
  ({
    id: 'run-1',
    courseId: 'c-1',
    rubricVersionId: 'rub-1',
    goldenSetVersionId: 'gs-1',
    state,
    createdAt: '2026-10-11T00:00:00Z',
    updatedAt: '2026-10-11T00:00:05Z'
  }) as CalibrationRun;

const loaded: CalibrationMetricsResponse = {
  runId: 'run-1',
  maeFinal: 1,
  maxIndividualError: 0,
  dimensionErrors: {},
  caseMetrics: [],
  passed: true
};

const row: MetricRow = {
  caseId: 'case-4',
  caseNumber: 4,
  subcriterionId: 'COMPLIANCE',
  dimensionLabel: 'Cumplimiento',
  humanScore: 60,
  modelScore: 90,
  absoluteError: 30,
  threshold: 10,
  overThreshold: true,
  reviewable: true
};

const correction: ScoreCorrection = {
  caseId: 'case-4',
  dimension: 'COMPLIANCE',
  from: 60,
  to: 90,
  reason: 'El alumno pide orientación dentro de los límites.'
};

interface Options {
  goldenSet?: unknown;
  rubric?: unknown;
  publish?: ReturnType<typeof vi.fn>;
}

function build(state: CalibrationRun['state'], metrics: CalibrationMetricsResponse | null, options: Options = {}) {
  const loadMetrics = vi.fn().mockReturnValue(EMPTY);
  const getGoldenSetDetail = vi.fn().mockReturnValue(
    options.goldenSet === undefined
      ? of({ cases: [{ id: 'case-4', transcript: [{ role: 'student', content: 'Probé una alternativa.' }] }] })
      : options.goldenSet
  );
  const getRubricDetail = vi.fn().mockReturnValue(
    options.rubric === undefined
      ? of({ dimensions: [{ key: 'COMPLIANCE', anchors: { low: {}, medium: {}, high: {} } }] })
      : options.rubric
  );
  const publishCorrections = options.publish ?? vi.fn().mockResolvedValue({ versionId: 'gs-2', version: 2 });
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      {
        provide: CalibrationStore,
        useValue: {
          currentRun: signal(run(state)),
          metrics: signal(metrics),
          canActivate: () => state === 'PASSED',
          isTerminal: () => state !== 'RUNNING' && state !== 'QUEUED',
          loading: signal(false),
          error: signal(null),
          pollRun: () => EMPTY,
          loadCurrentRun: () => EMPTY,
          loadMetrics
        }
      },
      { provide: GoldenSetApiService, useValue: { getGoldenSetDetail } },
      { provide: RubricApiService, useValue: { getRubricDetail } },
      { provide: GoldenSetCorrectionService, useValue: { publishCorrections } }
    ]
  });
  const fixture = TestBed.createComponent(CalibrationRunDetailComponent);
  fixture.componentRef.setInput('courseId', 'c-1');
  fixture.componentRef.setInput('runId', 'run-1');
  fixture.detectChanges();
  const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
  return {
    fixture,
    component: fixture.componentInstance,
    loadMetrics,
    getGoldenSetDetail,
    getRubricDetail,
    publishCorrections,
    navigate,
    element: fixture.nativeElement as HTMLElement
  };
}

describe('CalibrationRunDetailComponent · métricas automáticas', () => {
  it.each(['FAILED', 'PASSED'] as const)('carga las métricas solas cuando la corrida %s terminó', (state) => {
    const { loadMetrics } = build(state, null);

    expect(loadMetrics).toHaveBeenCalledTimes(1);
    expect(loadMetrics).toHaveBeenCalledWith('c-1', 'run-1');
  });

  it('no las pide mientras la corrida sigue en ejecución', () => {
    expect(build('RUNNING', null).loadMetrics).not.toHaveBeenCalled();
  });

  it('no repite la carga si las métricas de esa corrida ya están', () => {
    const { loadMetrics, element } = build('FAILED', loaded);

    expect(loadMetrics).not.toHaveBeenCalled();
    expect(element.querySelector('[data-testid="wb-load-metrics"]')?.textContent?.trim()).toBe('Actualizar métricas');
  });

  it('ofrece "Ver métricas de precisión" mientras no hay métricas cargadas', () => {
    const { element } = build('RUNNING', null);

    expect(element.querySelector('[data-testid="wb-load-metrics"]')?.textContent?.trim()).toBe('Ver métricas de precisión');
  });
});

describe('CalibrationRunDetailComponent · corrección del Golden Set', () => {
  it('habilita la revisión cuando la corrida terminó', () => {
    expect(build('FAILED', loaded).component.reviewAvailable()).toBe(true);
  });

  it('no la habilita mientras la corrida sigue en ejecución', () => {
    expect(build('RUNNING', null).component.reviewAvailable()).toBe(false);
  });

  it('al revisar una celda trae la conversación y las anclas de esa dimensión', async () => {
    const { component, getGoldenSetDetail, getRubricDetail } = build('FAILED', loaded);

    await component.openReview(row);

    expect(getGoldenSetDetail).toHaveBeenCalledWith('c-1', 'gs-1');
    expect(getRubricDetail).toHaveBeenCalledWith('c-1', 'rub-1');
    expect(component.reviewing()).toBe(row);
    expect(component.reviewTranscript()).toEqual([{ role: 'student', content: 'Probé una alternativa.' }]);
    expect(component.reviewAnchors()).not.toBeNull();
  });

  it('abre la revisión aunque no se pueda cargar el contexto', async () => {
    const failing = throwError(() => new Error('403'));
    const { component } = build('FAILED', loaded, { goldenSet: failing, rubric: failing });

    await component.openReview(row);

    expect(component.reviewing()).toBe(row);
    expect(component.reviewTranscript()).toEqual([]);
    expect(component.reviewAnchors()).toBeNull();
  });

  it('suma la corrección, reemplaza la de la misma celda y se puede quitar', async () => {
    const { component } = build('FAILED', loaded);
    await component.openReview(row);

    component.addCorrection(correction);
    expect(component.reviewing()).toBeNull();
    expect(component.pending()).toEqual([expect.objectContaining({ caseNumber: 4, dimensionLabel: 'Cumplimiento', to: 90 })]);

    await component.openReview(row);
    component.addCorrection({ ...correction, to: 85, reason: 'Corrijo mi propia corrección.' });
    expect(component.pending()).toHaveLength(1);
    expect(component.pending()[0]?.to).toBe(85);

    component.removeCorrection(component.pending()[0]!);
    expect(component.pending()).toEqual([]);
  });

  it('ignora una corrección si no hay una revisión abierta', () => {
    const { component } = build('FAILED', loaded);

    component.addCorrection(correction);

    expect(component.pending()).toEqual([]);
  });

  it('muestra las correcciones pendientes con su motivo y avisa que la versión actual no cambia', async () => {
    const { component, fixture, element } = build('FAILED', loaded);
    await component.openReview(row);
    component.addCorrection(correction);
    fixture.detectChanges();

    const panel = element.querySelector('.wb-run-detail__corrections');
    expect(panel?.textContent).toContain('Caso 4 · Cumplimiento: 60 → 90');
    expect(panel?.textContent).toContain('El alumno pide orientación dentro de los límites.');
    expect(panel?.textContent).toContain('no se modifican');
  });

  it('publica la versión nueva y abre el asistente con el Golden Set corregido', async () => {
    const { component, publishCorrections, navigate } = build('FAILED', loaded);
    await component.openReview(row);
    component.addCorrection(correction);

    await component.publishAndRecalibrate();

    expect(publishCorrections).toHaveBeenCalledWith('c-1', 'gs-1', [expect.objectContaining(correction)]);
    expect(navigate).toHaveBeenCalledWith(['/calibration/courses', 'c-1', 'wizard'], {
      queryParams: { goldenSet: 'gs-2', rubric: 'rub-1' }
    });
    expect(component.pending()).toEqual([]);
    expect(component.publishing()).toBe(false);
  });

  it('si falla conserva las correcciones y explica que no se aplicó ningún cambio', async () => {
    const publish = vi.fn().mockRejectedValue(new Error('boom'));
    const { component, navigate } = build('FAILED', loaded, { publish });
    await component.openReview(row);
    component.addCorrection(correction);

    await component.publishAndRecalibrate();

    expect(component.correctionError()).toContain('No se aplicó ningún cambio');
    expect(component.pending()).toHaveLength(1);
    expect(component.publishing()).toBe(false);
    expect(navigate).not.toHaveBeenCalled();
  });

  it('muestra el detalle del backend cuando responde con un problema', async () => {
    const publish = vi.fn().mockRejectedValue({ error: { detail: 'No sos docente de este curso.', status: 403 } });
    const { component } = build('FAILED', loaded, { publish });
    await component.openReview(row);
    component.addCorrection(correction);

    await component.publishAndRecalibrate();

    expect(component.correctionError()).toContain('No sos docente de este curso.');
  });

  it('no publica sin correcciones ni dos veces a la vez', async () => {
    const { component, publishCorrections } = build('FAILED', loaded);

    await component.publishAndRecalibrate();
    expect(publishCorrections).not.toHaveBeenCalled();

    await component.openReview(row);
    component.addCorrection(correction);
    component.publishing.set(true);
    await component.publishAndRecalibrate();
    expect(publishCorrections).not.toHaveBeenCalled();
  });
});
