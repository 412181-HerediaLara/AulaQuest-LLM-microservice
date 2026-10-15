import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { buildProblemDetail, humanMessageFor } from '../../../core/http/problem-detail.model';
import { generateUuidV4 } from '../../../core/util/uuid';
import { PresetApiService } from './preset-api.service';
import type {
  ClonedRubricResult,
  PresetDetail,
  PresetSummary,
  PresetVisibility,
  PublishPresetRequest
} from '../models/preset.models';

export interface PresetFilters {
  readonly query: string;
  readonly visibilityFilter: 'ALL' | PresetVisibility;
}

@Injectable({ providedIn: 'root' })
export class PresetStore {
  private readonly api = inject(PresetApiService);
  private readonly context = inject(WorkbenchContextStore);

  // Señales de Estado
  private readonly presetsState = signal<readonly PresetSummary[]>([]);
  private readonly selectedPresetState = signal<PresetDetail | null>(null);
  private readonly totalState = signal<number>(0);
  private readonly pageState = signal<number>(0);
  private readonly pageSizeState = signal<number>(20);
  private readonly loadingState = signal<boolean>(false);
  private readonly cloningState = signal<boolean>(false);
  private readonly publishingState = signal<boolean>(false);
  private readonly errorState = signal<string | null>(null);
  private readonly feedbackMessageState = signal<string | null>(null);

  // Filtros reactivos
  private readonly searchQueryState = signal<string>('');
  private readonly visibilityFilterState = signal<'ALL' | PresetVisibility>('ALL');

  // Señales Públicas Readonly
  readonly presets = this.presetsState.asReadonly();
  readonly selectedPreset = this.selectedPresetState.asReadonly();
  readonly total = this.totalState.asReadonly();
  readonly page = this.pageState.asReadonly();
  readonly pageSize = this.pageSizeState.asReadonly();
  readonly loading = this.loadingState.asReadonly();
  readonly cloning = this.cloningState.asReadonly();
  readonly publishing = this.publishingState.asReadonly();
  readonly error = this.errorState.asReadonly();
  readonly feedbackMessage = this.feedbackMessageState.asReadonly();
  readonly searchQuery = this.searchQueryState.asReadonly();
  readonly visibilityFilter = this.visibilityFilterState.asReadonly();

  // Señales Computadas
  readonly filteredPresets = computed(() => {
    const list = this.presetsState();
    const filter = this.visibilityFilterState();
    if (filter === 'ALL') return list;
    return list.filter((p) => p.visibility === filter);
  });

  readonly publicPresets = computed(() =>
    this.presetsState().filter((p) => p.visibility === 'PUBLIC')
  );

  readonly coursePresets = computed(() =>
    this.presetsState().filter((p) => p.visibility === 'COURSE')
  );

  readonly activeCourseId = computed(() => this.context.courseId());

  readonly canClone = computed(() => {
    const preset = this.selectedPresetState();
    const course = this.activeCourseId();
    return Boolean(preset && course && !this.cloningState());
  });

  // Acciones / Métodos Asíncronos

  async loadPresets(page = 0): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const response = await firstValueFrom(
        this.api.listPresets({
          q: this.searchQueryState(),
          courseId: this.activeCourseId(),
          page,
          size: this.pageSizeState()
        })
      );
      this.presetsState.set(response.items);
      this.totalState.set(response.total);
      this.pageState.set(response.page);
    } catch (err: unknown) {
      this.errorState.set(this.humanize(err, 'Error al cargar presets comunitarios'));
    } finally {
      this.loadingState.set(false);
    }
  }

  setSearchQuery(q: string): void {
    this.searchQueryState.set(q);
  }

  setVisibilityFilter(filter: 'ALL' | PresetVisibility): void {
    this.visibilityFilterState.set(filter);
  }

  async selectPreset(id: string): Promise<PresetDetail | null> {
    this.loadingState.set(true);
    this.errorState.set(null);
    this.selectedPresetState.set(null);
    try {
      const detail = await firstValueFrom(this.api.getPreset(id, this.activeCourseId()));
      this.selectedPresetState.set(detail);
      return detail;
    } catch (err: unknown) {
      this.errorState.set(this.humanize(err, 'Error al cargar el detalle del preset'));
      return null;
    } finally {
      this.loadingState.set(false);
    }
  }

  async cloneToActiveCourse(presetId?: string): Promise<ClonedRubricResult | null> {
    const targetPresetId = presetId ?? this.selectedPresetState()?.id;
    const courseId = this.activeCourseId();

    if (!targetPresetId || !courseId) {
      this.errorState.set('Debe seleccionar un preset y tener un curso activo en el contexto');
      return null;
    }

    this.cloningState.set(true);
    this.errorState.set(null);
    this.feedbackMessageState.set(null);

    try {
      const idempotencyKey = generateUuidV4();
      const result = await firstValueFrom(
        this.api.clonePresetToCourse(targetPresetId, courseId, idempotencyKey)
      );
      this.feedbackMessageState.set(
        `¡Preset clonado exitosamente en el curso como rúbrica "${result.name}" (v${result.version})!`
      );
      return result;
    } catch (err: unknown) {
      this.errorState.set(this.humanize(err, 'Error al clonar el preset al curso'));
      return null;
    } finally {
      this.cloningState.set(false);
    }
  }

  async publishPreset(request: PublishPresetRequest): Promise<PresetDetail | null> {
    this.publishingState.set(true);
    this.errorState.set(null);
    this.feedbackMessageState.set(null);

    try {
      const idempotencyKey = generateUuidV4();
      const created = await firstValueFrom(this.api.publishPreset(request, idempotencyKey));
      this.feedbackMessageState.set(`¡Plantilla "${created.title}" publicada con éxito!`);
      await this.loadPresets(0);
      return created;
    } catch (err: unknown) {
      this.errorState.set(this.humanize(err, 'Error al publicar la plantilla'));
      return null;
    } finally {
      this.publishingState.set(false);
    }
  }

  clearFeedback(): void {
    this.feedbackMessageState.set(null);
    this.errorState.set(null);
  }

  /** Traduce un error HTTP crudo a un mensaje humano, sin filtrar detalle técnico. */
  private humanize(err: unknown, fallback: string): string {
    if (err instanceof HttpErrorResponse) {
      return humanMessageFor(buildProblemDetail({ status: err.status, body: err.error }));
    }
    return fallback;
  }
}
