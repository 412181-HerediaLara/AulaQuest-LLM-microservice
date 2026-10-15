import type { GoldenSetDetail } from './golden-set.models';

/** @param scores puntajes de referencia de un caso
 * @param keys claves de dimensión requeridas
 * @return si el caso tiene un puntaje entero 0-100 para cada clave */
export function isCaseScoreComplete(
  scores: Record<string, number>,
  keys: readonly string[]
): boolean {
  return keys.every((key) => {
    const score = scores[key];
    return score !== null && score !== undefined && Number.isInteger(score) && score >= 0 && score <= 100;
  });
}

/** @param detail versión de Golden Set con sus casos
 * @param keys claves de dimensión requeridas
 * @return si todos los casos tienen puntaje completo para cada clave (falso si no tiene casos) */
export function isGoldenSetComplete(detail: GoldenSetDetail, keys: readonly string[]): boolean {
  return detail.cases.length > 0
    && detail.cases.every((caseItem) => isCaseScoreComplete(caseItem.referenceScores, keys));
}
