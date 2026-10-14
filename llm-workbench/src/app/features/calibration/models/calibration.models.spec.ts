import { describe, expect, it } from 'vitest';

import { aggregateMetrics, metricKey, type RawCalibrationMetrics } from './calibration.models';

describe('aggregateMetrics', () => {
  it('agrega el promedio, el máximo y el error máximo por dimensión de métricas caso-por-caso', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-1',
      metrics: [
        {
          caseId: 'case-1',
          subcriterionId: 'AUTONOMY',
          humanScore: 80,
          modelScore: 76,
          absoluteError: 4,
          threshold: 10
        },
        {
          caseId: 'case-2',
          subcriterionId: 'AUTONOMY',
          humanScore: 70,
          modelScore: 82,
          absoluteError: 12,
          threshold: 10
        },
        {
          caseId: 'case-3',
          subcriterionId: 'CLARITY',
          humanScore: 90,
          modelScore: 88,
          absoluteError: 2,
          threshold: 10
        }
      ]
    };

    const result = aggregateMetrics(raw);

    expect(result.runId).toBe('run-1');
    expect(result.maeFinal).toBeCloseTo((4 + 12 + 2) / 3, 10);
    expect(result.maxIndividualError).toBe(12);
    expect(result.dimensionErrors['AUTONOMY']).toBe(12);
    expect(result.dimensionErrors['CLARITY']).toBeCloseTo(2, 10);
    expect(result.caseMetrics).toHaveLength(3);
  });

  it('reprueba cuando el error máximo individual supera el umbral PAR-14 (> 10) aunque el MAE promedie bajo', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-2',
      metrics: [
        { caseId: 'c1', subcriterionId: 'EFFICIENCY', humanScore: 50, modelScore: 50, absoluteError: 0, threshold: 10 },
        { caseId: 'c2', subcriterionId: 'EFFICIENCY', humanScore: 50, modelScore: 65, absoluteError: 15, threshold: 10 }
      ]
    };

    const result = aggregateMetrics(raw);

    expect(result.maeFinal).toBe(7.5);
    expect(result.maxIndividualError).toBe(15);
    expect(result.passed).toBe(false);
  });

  it('aprueba cuando el MAE está exactamente en el umbral (<= 5) y el máximo en el umbral (<= 10)', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-3',
      metrics: [
        { caseId: 'c1', subcriterionId: 'PROGRESSION', humanScore: 50, modelScore: 50, absoluteError: 10, threshold: 10 },
        { caseId: 'c2', subcriterionId: 'PROGRESSION', humanScore: 50, modelScore: 50, absoluteError: 0, threshold: 10 }
      ]
    };

    const result = aggregateMetrics(raw);

    expect(result.maeFinal).toBe(5);
    expect(result.maxIndividualError).toBe(10);
    expect(result.passed).toBe(true);
  });

  it('trata 0 casos como aprobado trivialmente, sin dividir por cero', () => {
    const raw: RawCalibrationMetrics = { runId: 'run-empty', metrics: [] };

    const result = aggregateMetrics(raw);

    expect(result.maeFinal).toBe(0);
    expect(result.maxIndividualError).toBe(0);
    expect(result.dimensionErrors).toEqual({});
    expect(result.caseMetrics).toEqual([]);
    expect(result.passed).toBe(true);
  });

  it('agrupa por dimensión cuando la rúbrica es global y el subcriterio es null', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-global',
      metrics: [
        { caseId: 'c1', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 60, absoluteError: 30, threshold: 10 },
        { caseId: 'c2', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 },
        { caseId: 'c1', subcriterionId: null, dimension: 'CLARITY', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 }
      ]
    };

    const result = aggregateMetrics(raw);

    expect(result.dimensionErrors).toEqual({ PROGRESSION: 30, CLARITY: 0 });
    expect(metricKey(raw.metrics[0]!)).toBe('PROGRESSION');
  });

  it('usa el MAE y el error máximo oficiales de la corrida en vez de derivarlos de las filas', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-oficial',
      metrics: [
        { caseId: 'c1', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 60, absoluteError: 30, threshold: 10 },
        { caseId: 'c2', subcriterionId: null, dimension: 'PROGRESSION', humanScore: 90, modelScore: 90, absoluteError: 0, threshold: 10 }
      ]
    };

    const result = aggregateMetrics(raw, { maeFinal: 3.9, maxIndividualError: 30 });

    expect(result.maeFinal).toBe(3.9);
    expect(result.maxIndividualError).toBe(30);
    expect(result.passed).toBe(false);
  });

  it('mantiene las cifras oficiales aunque la corrida no tenga filas', () => {
    const result = aggregateMetrics({ runId: 'run-sin-filas', metrics: [] }, { maeFinal: 2.5, maxIndividualError: 5 });

    expect(result.maeFinal).toBe(2.5);
    expect(result.maxIndividualError).toBe(5);
    expect(result.passed).toBe(true);
  });

  it('deriva de las filas la cifra oficial que falte', () => {
    const raw: RawCalibrationMetrics = {
      runId: 'run-parcial',
      metrics: [
        { caseId: 'c1', subcriterionId: 'S1', humanScore: 50, modelScore: 60, absoluteError: 10, threshold: 10 }
      ]
    };

    const result = aggregateMetrics(raw, { maeFinal: null, maxIndividualError: undefined });

    expect(result.maeFinal).toBe(10);
    expect(result.maxIndividualError).toBe(10);
  });
});
