import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { EvaluatorSkillApiService } from './skill-api.service';
import type {
  CloneSkillLegacyRequest,
  CloneSkillVersionRequest,
  ContextBudgetEstimate,
  CourseSkillAttachment,
  CreateSkillRequest,
  CreateSkillVersionRequest,
  EvaluatorSkillSummary,
  EvaluatorSkillVersion,
  SkillState,
  UpdateSkillMetadataRequest
} from '../models/skill.models';

/**
 * Modelo usado para estimar el contexto del tab Skills.
 *
 * El backend resuelve tokenización exacta para modelos OpenAI y un fallback
 * determinista para cualquier otro identificador (`JtokkitContextBudgetEstimator`),
 * por lo que `unknown` es un valor de estimación válido.
 */
export const DEFAULT_CONTEXT_ESTIMATE_MODEL = 'unknown';

@Injectable({ providedIn: 'root' })
export class EvaluatorSkillStore {
  private readonly api = inject(EvaluatorSkillApiService);
  private readonly context = inject(WorkbenchContextStore);

  private readonly catalogState = signal<readonly EvaluatorSkillSummary[]>([]);
  private readonly selectedSkillVersionsState = signal<readonly EvaluatorSkillVersion[]>([]);
  private readonly courseSkillsState = signal<readonly CourseSkillAttachment[]>([]);
  private readonly contextEstimateState = signal<ContextBudgetEstimate | null>(null);
  private readonly loadingState = signal<boolean>(false);
  private readonly errorState = signal<string | null>(null);
  private readonly courseSkillsLoadFailedState = signal(false);

  readonly catalog = this.catalogState.asReadonly();
  readonly selectedSkillVersions = this.selectedSkillVersionsState.asReadonly();
  readonly courseSkills = this.courseSkillsState.asReadonly();
  readonly contextEstimate = this.contextEstimateState.asReadonly();
  readonly loading = this.loadingState.asReadonly();
  readonly error = this.errorState.asReadonly();
  readonly courseSkillsLoadFailed = this.courseSkillsLoadFailedState.asReadonly();

  readonly favoriteSkills = computed(() =>
    this.catalogState().filter((s) => s.isFavorite)
  );

  async loadCatalog(tag?: string): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const items = await firstValueFrom(this.api.getCatalog(tag));
      this.catalogState.set(items);
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al cargar catálogo');
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadCourseSkills(): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const items = await firstValueFrom(this.api.getCourseSkills(this.context.courseId()));
      this.courseSkillsState.set(items);
      this.courseSkillsLoadFailedState.set(false);
    } catch {
      this.courseSkillsLoadFailedState.set(true);
      this.errorState.set('No se pudieron cargar las asignaciones de skills del curso. Reintentá antes de guardar.');
    } finally {
      this.loadingState.set(false);
    }
  }

  async selectSkill(skillKey: string): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const versions = await firstValueFrom(this.api.getSkillVersions(skillKey));
      this.selectedSkillVersionsState.set(versions);
    } catch {
      this.errorState.set(`No se pudieron cargar las versiones de ${skillKey}.`);
    } finally {
      this.loadingState.set(false);
    }
  }

  async createSkill(request: CreateSkillRequest): Promise<EvaluatorSkillVersion> {
    this.loadingState.set(true);
    try {
      const created = await firstValueFrom(this.api.createSkill(request));
      await this.loadCatalog();
      return created;
    } finally {
      this.loadingState.set(false);
    }
  }

  async createSkillVersion(skillKey: string, request: CreateSkillVersionRequest): Promise<EvaluatorSkillVersion> {
    this.loadingState.set(true);
    try {
      const created = await firstValueFrom(this.api.createSkillVersion(skillKey, request));
      await this.selectSkill(skillKey);
      return created;
    } finally {
      this.loadingState.set(false);
    }
  }

  async transitionVersion(
    skillKey: string,
    skillVersionId: string,
    target: SkillState,
    reason: string
  ): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.transitionVersion(skillVersionId, { target, reason }));
      await this.selectSkill(skillKey);
      await this.loadCatalog();
    } finally {
      this.loadingState.set(false);
    }
  }

  /** Edita nombre/descripción/visibilidad sin crear una nueva versión. */
  async updateMetadata(
    skillKey: string,
    request: UpdateSkillMetadataRequest,
    ifMatch?: string
  ): Promise<EvaluatorSkillVersion> {
    this.loadingState.set(true);
    try {
      const updated = await firstValueFrom(this.api.updateMetadata(skillKey, request, ifMatch));
      await this.selectSkill(skillKey);
      await this.loadCatalog();
      return updated;
    } finally {
      this.loadingState.set(false);
    }
  }

  /** Clona una skill existente (ruta legacy por clave) a una nueva clave/nombre. */
  async cloneSkill(skillKey: string, request: CloneSkillLegacyRequest): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.cloneLegacy(skillKey, request));
      await this.loadCatalog();
    } finally {
      this.loadingState.set(false);
    }
  }

  /** Clona una versión pública a una skill privada e independiente (contrato versionado). */
  async cloneVersion(skillVersionId: string, request: CloneSkillVersionRequest): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.cloneVersion(skillVersionId, request));
      await this.loadCatalog();
    } finally {
      this.loadingState.set(false);
    }
  }

  async updateCourseSkills(skillKeys: readonly string[]): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.updateCourseSkills(this.context.courseId(), skillKeys));
      await this.loadCourseSkills();
    } finally {
      this.loadingState.set(false);
    }
  }

  async estimateContext(
    components: Readonly<Record<string, string>>,
    model: string = DEFAULT_CONTEXT_ESTIMATE_MODEL
  ): Promise<ContextBudgetEstimate> {
    const res = await firstValueFrom(this.api.estimateContext(model, components));
    this.contextEstimateState.set(res);
    return res;
  }
}
