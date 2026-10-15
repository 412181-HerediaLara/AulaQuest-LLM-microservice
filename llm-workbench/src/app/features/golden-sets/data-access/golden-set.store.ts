import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GOLDEN_SET_DETAILS_BATCH_LIMIT } from '../models/golden-set.models';
import { GoldenSetApiService } from './golden-set-api.service';
import type {
  CourseGoldenSetView,
  CreateGoldenSetDraftRequest,
  EligibleInteraction,
  GoldenSetCaseInput,
  GoldenSetDetail,
  ImportBatch,
  SyntheticCaseRequest,
  SyntheticProposalResponse
} from '../models/golden-set.models';

@Injectable({ providedIn: 'root' })
export class GoldenSetStore {
  private readonly api = inject(GoldenSetApiService);
  private readonly context = inject(WorkbenchContextStore);

  private readonly setsState = signal<readonly CourseGoldenSetView[]>([]);
  private readonly selectedDetailState = signal<GoldenSetDetail | null>(null);
  private readonly eligibleInteractionsState = signal<readonly EligibleInteraction[]>([]);
  private readonly currentBatchState = signal<ImportBatch | null>(null);
  private readonly loadingState = signal<boolean>(false);
  private readonly errorState = signal<string | null>(null);

  readonly sets = this.setsState.asReadonly();
  readonly selectedDetail = this.selectedDetailState.asReadonly();
  readonly eligibleInteractions = this.eligibleInteractionsState.asReadonly();
  readonly currentBatch = this.currentBatchState.asReadonly();
  readonly loading = this.loadingState.asReadonly();
  readonly error = this.errorState.asReadonly();

  readonly publishedSets = computed(() =>
    this.setsState().filter((set) => set.state === 'PUBLISHED')
  );

  readonly draftSets = computed(() =>
    this.setsState().filter((set) => set.state === 'DRAFT')
  );

  async loadSets(): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const items = await firstValueFrom(this.api.listGoldenSets(this.context.courseId()));
      this.setsState.set(items);
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al cargar Golden Sets');
    } finally {
      this.loadingState.set(false);
    }
  }

  async selectSet(versionId: string): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const detail = await firstValueFrom(
        this.api.getGoldenSetDetail(this.context.courseId(), versionId)
      );
      this.selectedDetailState.set(detail);
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al cargar detalle');
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadDetailsBatch(versionIds: readonly string[]): Promise<readonly GoldenSetDetail[]> {
    const batches: string[][] = [];
    for (let offset = 0; offset < versionIds.length; offset += GOLDEN_SET_DETAILS_BATCH_LIMIT) {
      batches.push(versionIds.slice(offset, offset + GOLDEN_SET_DETAILS_BATCH_LIMIT));
    }
    const results = await Promise.all(
      batches.map((batch) =>
        firstValueFrom(this.api.getGoldenSetDetailsBatch(this.context.courseId(), batch))
      )
    );
    return results.flat();
  }

  async createDraft(request: CreateGoldenSetDraftRequest): Promise<CourseGoldenSetView> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const created = await firstValueFrom(this.api.createDraft(this.context.courseId(), request));
      await this.loadSets();
      return created;
    } finally {
      this.loadingState.set(false);
    }
  }

  async addCase(versionId: string, input: GoldenSetCaseInput): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.addCase(this.context.courseId(), versionId, input));
      await this.selectSet(versionId);
      await this.loadSets();
    } finally {
      this.loadingState.set(false);
    }
  }

  async updateCase(versionId: string, caseId: string, input: GoldenSetCaseInput): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.updateCase(this.context.courseId(), versionId, caseId, input));
      await this.selectSet(versionId);
      await this.loadSets();
    } finally {
      this.loadingState.set(false);
    }
  }

  async publish(versionId: string): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.publish(this.context.courseId(), versionId));
      await this.selectSet(versionId);
      await this.loadSets();
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadEligibleInteractions(): Promise<void> {
    try {
      const items = await firstValueFrom(
        this.api.getEligibleInteractions(this.context.courseId())
      );
      this.eligibleInteractionsState.set(items);
    } catch {
      this.eligibleInteractionsState.set([]);
    }
  }

  /**
   * Devuelve la propuesta asíncrona tal cual la expone el backend (202,
   * `SyntheticProposalResponse`). No es un `GoldenSetCaseInput` listo para
   * agregar: la pantalla debe revisar `items` antes de ofrecer agregarlos.
   */
  async generateSyntheticCase(request: SyntheticCaseRequest): Promise<SyntheticProposalResponse> {
    return firstValueFrom(this.api.generateSyntheticCase(this.context.courseId(), request));
  }

  async createAndValidateBatch(
    versionId: string,
    format: 'JSON' | 'CSV',
    rows: readonly Record<string, unknown>[],
    idempotencyKey: string
  ): Promise<ImportBatch> {
    this.loadingState.set(true);
    try {
      const batch = await firstValueFrom(
        this.api.createImportBatch(
          this.context.courseId(),
          { goldenSetVersionId: versionId, format, rows },
          idempotencyKey
        )
      );
      const validated = await firstValueFrom(
        this.api.validateImportBatch(this.context.courseId(), batch.id)
      );
      this.currentBatchState.set(validated);
      return validated;
    } finally {
      this.loadingState.set(false);
    }
  }

  /** El commit confirma con 201 sin cuerpo; el estado posterior se refleja recargando detalle y lista. */
  async commitBatch(batchId: string, versionId: string): Promise<void> {
    this.loadingState.set(true);
    try {
      await firstValueFrom(this.api.commitImportBatch(this.context.courseId(), batchId));
      this.currentBatchState.set(null);
      await this.selectSet(versionId);
      await this.loadSets();
    } finally {
      this.loadingState.set(false);
    }
  }
}
