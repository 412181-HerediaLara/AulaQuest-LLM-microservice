import { TestBed } from '@angular/core/testing';
import { of, throwError } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';

import type { GoldenSetCaseDetail, GoldenSetDetail, ScoreCorrection } from '../models/golden-set.models';
import { GoldenSetApiService } from './golden-set-api.service';
import { GoldenSetCorrectionService, planCaseUpdates } from './golden-set-correction.service';

const caseDetail = (id: string, order: number, scores: Record<string, number>, justifications?: Record<string, string>) =>
  ({
    id,
    order,
    author: 'u-1',
    reviewState: 'DRAFT',
    source: 'manual',
    transcript: [{ role: 'student', content: `mensaje ${order}` }],
    challengeContext: { challenge: `Caso demo ${order}` },
    referenceScores: scores,
    scoreJustifications: justifications
  }) as unknown as GoldenSetCaseDetail;

const set = (id: string, version: number, cases: GoldenSetCaseDetail[]): GoldenSetDetail =>
  ({ id, familyId: 'fam', name: 'Set', version, state: 'PUBLISHED', cases }) as GoldenSetDetail;

const base = set('v1', 1, [
  caseDetail('b-0', 0, { COMPLIANCE: 90, CLARITY: 90 }),
  caseDetail('b-3', 3, { COMPLIANCE: 60, CLARITY: 60 }, { CLARITY: 'ya justificado' })
]);
const draft = set('v2', 2, [
  caseDetail('d-0', 0, { COMPLIANCE: 90, CLARITY: 90 }),
  caseDetail('d-3', 3, { COMPLIANCE: 60, CLARITY: 60 }, { CLARITY: 'ya justificado' })
]);

const correction: ScoreCorrection = {
  caseId: 'b-3',
  dimension: 'COMPLIANCE',
  from: 60,
  to: 90,
  reason: 'El alumno pide orientación dentro de los límites.'
};

describe('planCaseUpdates', () => {
  it('empareja el caso por orden y cambia solo la dimensión corregida', () => {
    const [update] = planCaseUpdates(base, draft, [correction]);

    expect(update?.caseId).toBe('d-3');
    expect(update?.input.referenceScores).toEqual({ COMPLIANCE: 90, CLARITY: 60 });
    expect(update?.input.transcript).toEqual([{ role: 'student', content: 'mensaje 3' }]);
    expect(update?.input.challengeContext).toEqual({ challenge: 'Caso demo 3' });
  });

  it('parte de justificaciones vacías cuando el caso no tenía ninguna', () => {
    const sinJustificaciones = set('v2', 2, [caseDetail('d-0', 0, { COMPLIANCE: 60, CLARITY: 60 })]);
    const [update] = planCaseUpdates(base, sinJustificaciones, [
      { caseId: 'b-0', dimension: 'COMPLIANCE', from: 90, to: 70, reason: 'ajuste' }
    ]);
    expect(update?.input.referenceFeedback).toEqual({ COMPLIANCE: 'ajuste' });
  });

  it('guarda el motivo sin pisar las justificaciones que el caso ya tenía', () => {
    const [update] = planCaseUpdates(base, draft, [correction]);

    expect(update?.input.referenceFeedback).toEqual({
      CLARITY: 'ya justificado',
      COMPLIANCE: 'El alumno pide orientación dentro de los límites.'
    });
  });

  it('agrupa varias correcciones de un mismo caso en una sola actualización', () => {
    const updates = planCaseUpdates(base, draft, [
      correction,
      { ...correction, dimension: 'CLARITY', from: 60, to: 90, reason: 'Pregunta con contexto suficiente.' }
    ]);

    expect(updates).toHaveLength(1);
    expect(updates[0]?.input.referenceScores).toEqual({ COMPLIANCE: 90, CLARITY: 90 });
  });

  it('falla si el caso no existe en el borrador nuevo', () => {
    expect(() => planCaseUpdates(base, set('v2', 2, []), [correction])).toThrow('no contiene el caso');
    expect(() => planCaseUpdates(base, draft, [{ ...correction, caseId: 'inexistente' }])).toThrow('no contiene el caso');
  });
});

function build(overrides: Partial<Record<keyof GoldenSetApiService, unknown>> = {}) {
  const api = {
    getGoldenSetDetail: vi.fn((_course: string, id: string) => of(id === 'v1' ? base : draft)),
    createNextVersion: vi.fn(() => of({ id: 'v2', version: 2 })),
    updateCase: vi.fn(() => of({})),
    publish: vi.fn(() => of(undefined)),
    deleteDraft: vi.fn(() => of(undefined)),
    ...overrides
  };
  TestBed.configureTestingModule({ providers: [{ provide: GoldenSetApiService, useValue: api }] });
  return { api, service: TestBed.inject(GoldenSetCorrectionService) };
}

describe('GoldenSetCorrectionService', () => {
  it('crea la versión siguiente, corrige el caso y la publica', async () => {
    const { api, service } = build();

    const result = await service.publishCorrections('course-1', 'v1', [correction]);

    expect(result).toEqual({ versionId: 'v2', version: 2 });
    expect(api.createNextVersion).toHaveBeenCalledWith('course-1', 'v1');
    expect(api.updateCase).toHaveBeenCalledTimes(1);
    expect(api.updateCase).toHaveBeenCalledWith('course-1', 'v2', 'd-3', expect.objectContaining({ referenceScores: { COMPLIANCE: 90, CLARITY: 60 } }));
    expect(api.publish).toHaveBeenCalledWith('course-1', 'v2');
    expect(api.deleteDraft).not.toHaveBeenCalled();
  });

  it('descarta el borrador si falla la actualización de un caso y propaga el error', async () => {
    const { api, service } = build({ updateCase: vi.fn(() => throwError(() => new Error('400'))) });

    await expect(service.publishCorrections('course-1', 'v1', [correction])).rejects.toThrow('400');

    expect(api.deleteDraft).toHaveBeenCalledWith('course-1', 'v2');
    expect(api.publish).not.toHaveBeenCalled();
  });

  it('descarta el borrador si falla la publicación', async () => {
    const { api, service } = build({ publish: vi.fn(() => throwError(() => new Error('409'))) });

    await expect(service.publishCorrections('course-1', 'v1', [correction])).rejects.toThrow('409');

    expect(api.deleteDraft).toHaveBeenCalledWith('course-1', 'v2');
  });

  it('propaga el error original aunque no se pueda descartar el borrador', async () => {
    const { service } = build({
      publish: vi.fn(() => throwError(() => new Error('409'))),
      deleteDraft: vi.fn(() => throwError(() => new Error('no se pudo borrar')))
    });

    await expect(service.publishCorrections('course-1', 'v1', [correction])).rejects.toThrow('409');
  });

  it('no crea ninguna versión si no se puede leer la versión base', async () => {
    const { api, service } = build({ getGoldenSetDetail: vi.fn(() => throwError(() => new Error('403'))) });

    await expect(service.publishCorrections('course-1', 'v1', [correction])).rejects.toThrow('403');

    expect(api.createNextVersion).not.toHaveBeenCalled();
  });
});
