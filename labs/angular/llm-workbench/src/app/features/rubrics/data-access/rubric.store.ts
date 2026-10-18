import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { RubricApiService } from './rubric-api.service';
import type {
  CreateRubricDraftRequest,
  RubricDimension,
  RubricSummary,
  RubricTemplateSummary,
  RubricVersion
} from '../models/rubric.models';

@Injectable({ providedIn: 'root' })
export class RubricStore {
  private readonly api = inject(RubricApiService);
  private readonly context = inject(WorkbenchContextStore);

  private readonly rubricsState = signal<readonly RubricSummary[]>([]);
  private readonly templatesState = signal<readonly RubricTemplateSummary[]>([]);
  private readonly selectedRubricState = signal<RubricVersion | null>(null);
  private readonly loadingState = signal<boolean>(false);
  private readonly errorState = signal<string | null>(null);

  readonly rubrics = this.rubricsState.asReadonly();
  readonly templates = this.templatesState.asReadonly();
  readonly selectedRubric = this.selectedRubricState.asReadonly();
  readonly loading = this.loadingState.asReadonly();
  readonly error = this.errorState.asReadonly();

  readonly publishedRubrics = computed(() =>
    this.rubricsState().filter((r) => r.state === 'PUBLISHED')
  );

  readonly draftRubrics = computed(() =>
    this.rubricsState().filter((r) => r.state === 'DRAFT')
  );

  /** Suma reactiva de los pesos de las dimensiones de la rúbrica seleccionada */
  readonly totalWeight = computed(() => {
    const rubric = this.selectedRubricState();
    if (!rubric) return 0;
    return rubric.dimensions.reduce((acc, dim) => acc + (dim.weight ?? 0), 0);
  });

  /** Validador defensivo: la suma debe ser exactamente 100 */
  readonly isWeightValid = computed(() => Math.abs(this.totalWeight() - 100) < 0.01);

  async loadRubrics(): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const items = await firstValueFrom(this.api.listRubrics(this.context.courseId()));
      this.rubricsState.set(items);
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al cargar rúbricas');
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadTemplates(): Promise<void> {
    try {
      const templates = await firstValueFrom(this.api.listTemplates());
      this.templatesState.set(templates);
    } catch {
      this.templatesState.set([]);
    }
  }

  async selectRubric(versionId: string): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const detail = await firstValueFrom(
        this.api.getRubricDetail(this.context.courseId(), versionId)
      );
      this.selectedRubricState.set(detail);
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al cargar detalle');
    } finally {
      this.loadingState.set(false);
    }
  }

  async createDraft(request: CreateRubricDraftRequest): Promise<RubricVersion> {
    this.loadingState.set(true);
    try {
      const created = await firstValueFrom(this.api.createDraft(this.context.courseId(), request));
      await this.loadRubrics();
      await this.selectRubric(created.id);
      return created;
    } finally {
      this.loadingState.set(false);
    }
  }

  async updateDimensions(versionId: string, dimensions: readonly RubricDimension[]): Promise<void> {
    const current = this.selectedRubricState();
    if (!current || current.id !== versionId) {
      throw new Error('No hay una rúbrica seleccionada para guardar dimensiones');
    }
    this.loadingState.set(true);
    try {
      const updated = await firstValueFrom(
        this.api.updateDimensions(this.context.courseId(), versionId, current.revision, {
          name: current.name,
          dimensions
        })
      );
      this.selectedRubricState.set(updated);
    } finally {
      this.loadingState.set(false);
    }
  }

  async publish(versionId: string): Promise<void> {
    if (!this.isWeightValid()) {
      throw new Error('La suma de pesos de las dimensiones debe ser exactamente 100%');
    }
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.publish(this.context.courseId(), versionId));
      await this.selectRubric(versionId);
      await this.loadRubrics();
    } finally {
      this.loadingState.set(false);
    }
  }

  async createNextVersion(versionId: string): Promise<RubricVersion> {
    this.loadingState.set(true);
    try {
      const nextVer = await firstValueFrom(
        this.api.createNextVersion(this.context.courseId(), versionId)
      );
      await this.loadRubrics();
      await this.selectRubric(nextVer.id);
      return nextVer;
    } finally {
      this.loadingState.set(false);
    }
  }
}
