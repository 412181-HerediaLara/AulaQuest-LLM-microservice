import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';

import { environment } from '../../../../environments/environment';
import { generateUuidV4 } from '../../../core/util/uuid';
import type { CalibrationDraft, CalibrationDraftResources } from '../models/calibration.models';

/** Selección de recursos tal como la acepta el backend (el desafío lo fija el borrador). */
export interface DraftSelectionBody {
  readonly rubricVersionId: string | null;
  readonly goldenSetVersionId: string | null;
  readonly challengeId?: string;
  readonly skillVersionIds: readonly string[];
}

/**
 * Borradores privados de calibración (`/courses/{id}/calibration-drafts`). Un borrador con
 * `challengeId` es la subcalibración de ese desafío: guarda la rúbrica, el Golden Set y lo que el
 * docente eligió, sin ejecutar nada. Estas mutaciones exigen `Idempotency-Key`, que se envía acá
 * porque la ruta no está en la lista del interceptor.
 */
@Injectable({ providedIn: 'root' })
export class CalibrationDraftApiService {
  private readonly http = inject(HttpClient);
  private readonly base = environment.baseUrl;

  private path(courseId: string): string {
    return `${this.base}/courses/${courseId}/calibration-drafts`;
  }

  private headers(): HttpHeaders {
    return new HttpHeaders({ 'Idempotency-Key': generateUuidV4() });
  }

  createDraft(
    courseId: string,
    challengeId: string,
    baseline: string,
    selection: DraftSelectionBody
  ): Observable<CalibrationDraft> {
    return this.http.post<CalibrationDraft>(
      this.path(courseId),
      { challengeId, baseline, selection },
      { headers: this.headers() }
    );
  }

  getDraft(courseId: string, draftId: string): Observable<CalibrationDraft> {
    return this.http.get<CalibrationDraft>(`${this.path(courseId)}/${draftId}`);
  }

  getResources(courseId: string, draftId: string): Observable<CalibrationDraftResources> {
    return this.http.get<CalibrationDraftResources>(`${this.path(courseId)}/${draftId}/resources`);
  }

  updateDraft(
    courseId: string,
    draftId: string,
    revision: number,
    baseline: string,
    selection: DraftSelectionBody
  ): Observable<CalibrationDraft> {
    return this.http.patch<CalibrationDraft>(
      `${this.path(courseId)}/${draftId}`,
      { revision, baseline, selection },
      { headers: this.headers() }
    );
  }
}
