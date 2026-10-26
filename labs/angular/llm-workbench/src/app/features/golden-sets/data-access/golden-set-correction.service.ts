import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import type {
  GoldenSetCaseInput,
  GoldenSetDetail,
  PublishedCorrection,
  ScoreCorrection
} from '../models/golden-set.models';
import { GoldenSetApiService } from './golden-set-api.service';

/** Cambios a aplicar sobre un caso del borrador de la versión siguiente. */
export interface CaseUpdate {
  readonly caseId: string;
  readonly input: GoldenSetCaseInput;
}

/**
 * Arma las actualizaciones del borrador a partir de las correcciones pedidas sobre la
 * versión base. Los casos se emparejan por orden porque la versión siguiente los copia
 * con ids nuevos.
 *
 * @throws Error si una corrección apunta a un caso que no existe en alguna de las dos versiones.
 */
export function planCaseUpdates(
  base: GoldenSetDetail,
  draft: GoldenSetDetail,
  corrections: readonly ScoreCorrection[]
): readonly CaseUpdate[] {
  const byCase = new Map<string, ScoreCorrection[]>();
  for (const correction of corrections) {
    byCase.set(correction.caseId, [...(byCase.get(correction.caseId) ?? []), correction]);
  }
  return [...byCase.entries()].map(([baseCaseId, changes]) => {
    const baseCase = base.cases.find((item) => item.id === baseCaseId);
    const draftCase = draft.cases.find((item) => item.order === baseCase?.order);
    if (baseCase === undefined || draftCase === undefined) {
      throw new Error('El nuevo borrador no contiene el caso que se quiere corregir.');
    }
    const referenceScores = { ...draftCase.referenceScores };
    const justifications: Record<string, string> = { ...(draftCase.scoreJustifications ?? {}) };
    for (const change of changes) {
      referenceScores[change.dimension] = change.to;
      justifications[change.dimension] = change.reason;
    }
    return {
      caseId: draftCase.id,
      input: {
        transcript: draftCase.transcript,
        challengeContext: draftCase.challengeContext,
        metadata: draftCase.metadata,
        author: draftCase.author,
        referenceScores,
        referenceFeedback: justifications
      }
    };
  });
}

/**
 * Publica una versión nueva del Golden Set con puntajes corregidos por el docente.
 *
 * Un Golden Set publicado no se edita: se crea la versión siguiente (borrador), se
 * corrigen los casos con su motivo y se publica. La versión anterior y las corridas que
 * la usaron quedan intactas. Si algo falla a mitad, se descarta el borrador para no
 * dejar versiones a medio hacer.
 */
@Injectable({ providedIn: 'root' })
export class GoldenSetCorrectionService {
  private readonly api = inject(GoldenSetApiService);

  async publishCorrections(
    courseId: string,
    baseVersionId: string,
    corrections: readonly ScoreCorrection[]
  ): Promise<PublishedCorrection> {
    const base = await firstValueFrom(this.api.getGoldenSetDetail(courseId, baseVersionId));
    const next = await firstValueFrom(this.api.createNextVersion(courseId, baseVersionId));
    try {
      const draft = await firstValueFrom(this.api.getGoldenSetDetail(courseId, next.id));
      for (const update of planCaseUpdates(base, draft, corrections)) {
        await firstValueFrom(this.api.updateCase(courseId, next.id, update.caseId, update.input));
      }
      await firstValueFrom(this.api.publish(courseId, next.id));
      return { versionId: next.id, version: next.version };
    } catch (error: unknown) {
      await firstValueFrom(this.api.deleteDraft(courseId, next.id)).catch(() => undefined);
      throw error;
    }
  }
}
