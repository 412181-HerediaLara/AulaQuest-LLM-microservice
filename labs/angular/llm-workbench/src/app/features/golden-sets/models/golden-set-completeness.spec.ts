import { describe, expect, it } from 'vitest';

import { isCaseScoreComplete, isGoldenSetComplete } from './golden-set-completeness';
import type { GoldenSetCaseDetail, GoldenSetDetail } from './golden-set.models';

function caseWith(referenceScores: Record<string, number>): GoldenSetCaseDetail {
  return {
    id: 'case-1',
    order: 0,
    author: 'author-1',
    reviewState: 'DRAFT',
    transcript: [],
    source: 'MANUAL',
    referenceScores
  };
}

function detailWith(cases: readonly GoldenSetCaseDetail[]): GoldenSetDetail {
  return { id: 'gs-1', familyId: 'family-1', name: 'Golden', version: 1, state: 'DRAFT', cases };
}

describe('isCaseScoreComplete', () => {
  it('es true cuando todas las claves tienen un puntaje entero 0-100', () => {
    expect(isCaseScoreComplete({ foco: 70, rigor: 80 }, ['foco', 'rigor'])).toBe(true);
  });

  it('es false cuando falta una clave', () => {
    expect(isCaseScoreComplete({ foco: 70 }, ['foco', 'rigor'])).toBe(false);
  });

  it('es false cuando un puntaje está fuera de rango', () => {
    expect(isCaseScoreComplete({ foco: 70, rigor: 150 }, ['foco', 'rigor'])).toBe(false);
  });

  it('es false cuando un puntaje no es entero', () => {
    expect(isCaseScoreComplete({ foco: 70.5 }, ['foco'])).toBe(false);
  });

  it('es true sin claves requeridas', () => {
    expect(isCaseScoreComplete({}, [])).toBe(true);
  });
});

describe('isGoldenSetComplete', () => {
  it('es true cuando todos los casos tienen las claves completas', () => {
    const detail = detailWith([caseWith({ foco: 70, rigor: 80 }), caseWith({ foco: 90, rigor: 60 })]);
    expect(isGoldenSetComplete(detail, ['foco', 'rigor'])).toBe(true);
  });

  it('es false cuando un caso le falta una clave', () => {
    const detail = detailWith([caseWith({ foco: 70, rigor: 80 }), caseWith({ foco: 90 })]);
    expect(isGoldenSetComplete(detail, ['foco', 'rigor'])).toBe(false);
  });

  it('es false cuando no hay casos', () => {
    expect(isGoldenSetComplete(detailWith([]), ['foco'])).toBe(false);
  });
});
