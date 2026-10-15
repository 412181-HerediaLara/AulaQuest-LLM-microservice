import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { CalibrationDraft, ChallengeDraftSelection } from '../models/calibration.models';
import { CalibrationDraftApiService, type DraftSelectionBody } from './calibration-draft-api.service';
import { friendlyStatusMessage } from './calibration-store';

const STORAGE_PREFIX = 'wb.subcalibration-draft.';
const BASELINE_SOURCE = 'workbench-subcalibration';

interface KnownDraft {
  readonly id: string;
  readonly revision: number;
}

/** Texto del `baseline` del borrador: lo que el asistente guarda además de la selección de recursos. */
export function buildBaseline(selection: ChallengeDraftSelection): string {
  return JSON.stringify({ source: BASELINE_SOURCE, skillKeys: selection.skillKeys });
}

/** Lee las skills guardadas en el `baseline`; un texto inválido o ajeno no rompe nada. */
export function parseSkillKeys(baseline: string): readonly string[] {
  try {
    const value = JSON.parse(baseline) as { skillKeys?: unknown };
    return Array.isArray(value.skillKeys)
      ? value.skillKeys.filter((item): item is string => typeof item === 'string')
      : [];
  } catch {
    return [];
  }
}

/**
 * Borrador de la subcalibración de un desafío. Cada docente tiene a lo sumo uno por desafío: el
 * backend no lista borradores propios, así que el id se recuerda en el navegador y se recupera
 * con `GET`. Guardar crea el borrador la primera vez y después lo actualiza con control de revisión.
 */
@Injectable({ providedIn: 'root' })
export class SubcalibrationStore {
  private readonly api = inject(CalibrationDraftApiService);
  private readonly context = inject(WorkbenchContextStore);
  private known: KnownDraft | null = null;

  /** Lo último que se guardó para el desafío cargado; `null` si todavía no hay borrador. */
  readonly selection = signal<ChallengeDraftSelection | null>(null);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  /** Momento del último guardado exitoso, para mostrárselo al docente. */
  readonly savedAt = signal<string | null>(null);

  private key(courseId: string, challengeId: string): string {
    return `${STORAGE_PREFIX}${this.context.actorId()}.${courseId}.${challengeId}`;
  }

  private forget(courseId: string, challengeId: string): void {
    this.known = null;
    this.selection.set(null);
    localStorage.removeItem(this.key(courseId, challengeId));
  }

  /** Recupera el borrador guardado del desafío, si existe y sigue editable. */
  async load(courseId: string, challengeId: string): Promise<void> {
    this.loading.set(true);
    this.error.set(null);
    this.savedAt.set(null);
    this.known = null;
    this.selection.set(null);
    const draftId = localStorage.getItem(this.key(courseId, challengeId));
    try {
      if (draftId === null) {
        return;
      }
      const draft = await firstValueFrom(this.api.getDraft(courseId, draftId));
      if (draft.state !== 'DRAFT') {
        this.forget(courseId, challengeId);
        return;
      }
      const resources = await firstValueFrom(this.api.getResources(courseId, draftId));
      this.known = { id: draft.draftId, revision: draft.revision };
      this.selection.set({
        rubricVersionId: resources.rubricVersionId ?? null,
        goldenSetVersionId: resources.goldenSetVersionId ?? null,
        skillKeys: parseSkillKeys(draft.baseline)
      });
      this.savedAt.set(draft.updatedAt);
    } catch (error: unknown) {
      if (error instanceof HttpErrorResponse && error.status === 404) {
        this.forget(courseId, challengeId);
      } else {
        this.error.set('No se pudo recuperar el borrador. Conservamos su referencia para reintentar.');
      }
    } finally {
      this.loading.set(false);
    }
  }

  /** Guarda la selección como borrador del desafío. Devuelve `true` si se guardó. */
  async save(courseId: string, challengeId: string, selection: ChallengeDraftSelection): Promise<boolean> {
    this.saving.set(true);
    this.error.set(null);
    const body: DraftSelectionBody = {
      rubricVersionId: selection.rubricVersionId,
      goldenSetVersionId: selection.goldenSetVersionId,
      challengeId,
      skillVersionIds: []
    };
    const baseline = buildBaseline(selection);
    try {
      const saved = await this.persist(courseId, challengeId, baseline, body);
      this.known = { id: saved.draftId, revision: saved.revision };
      localStorage.setItem(this.key(courseId, challengeId), saved.draftId);
      this.selection.set(selection);
      this.savedAt.set(saved.updatedAt);
      return true;
    } catch (error: unknown) {
      this.error.set(
        error instanceof HttpErrorResponse
          ? ((error.error as { detail?: string } | null)?.detail ?? friendlyStatusMessage(error.status))
          : 'No se pudo guardar la subcalibración.'
      );
      return false;
    } finally {
      this.saving.set(false);
    }
  }

  private async persist(
    courseId: string,
    challengeId: string,
    baseline: string,
    body: DraftSelectionBody
  ): Promise<CalibrationDraft> {
    const known = this.known;
    if (known === null) {
      return firstValueFrom(this.api.createDraft(courseId, challengeId, baseline, body));
    }
    try {
      return await firstValueFrom(this.api.updateDraft(courseId, known.id, known.revision, baseline, body));
    } catch (error: unknown) {
      if (!(error instanceof HttpErrorResponse) || error.status !== 409) {
        throw error;
      }
      // La revisión quedó vieja (otra pestaña guardó): se toma la vigente y se reintenta una vez.
      const latest = await firstValueFrom(this.api.getDraft(courseId, known.id));
      return firstValueFrom(this.api.updateDraft(courseId, known.id, latest.revision, baseline, body));
    }
  }
}
