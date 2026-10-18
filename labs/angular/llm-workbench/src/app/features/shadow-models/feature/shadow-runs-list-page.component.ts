import { DecimalPipe, SlicePipe } from '@angular/common';
import { CdkTrapFocus } from '@angular/cdk/a11y';
import {
  GenericBadge,
  GenericButton,
  GenericDrawer,
  GenericInput,
  GenericSelect,
  GenericTable,
  GenericTableCell,
  type GenericSelectOption,
  type GenericTableColumn,
  type GenericTableRow,
  type Tone
} from '@2026-p4-fe/ui';

import { ChangeDetectionStrategy, Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { ShadowModelsStore } from '../data-access/shadow-models.store';
import type { ShadowRunSource, StartShadowRunRequest } from '../models/shadow-models.models';

@Component({
  selector: 'wb-shadow-runs-list-page',
  standalone: true,
  imports: [DecimalPipe, SlicePipe, CdkTrapFocus, GenericBadge, GenericButton, GenericDrawer, GenericInput, GenericSelect, GenericTable, GenericTableCell],
  templateUrl: './shadow-runs-list-page.component.html',
  styleUrl: './shadow-runs-list-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ShadowRunsListPageComponent {
  private readonly router = inject(Router);
  private readonly context = inject(WorkbenchContextStore);
  readonly store = inject(ShadowModelsStore);

  constructor() {
    effect(() => {
      this.context.courseId();
      this.context.mode();
      untracked(() => void this.store.loadShadowRuns());
    });
  }

  readonly shadowRuns = this.store.shadowRuns;
  readonly loading = this.store.loading;

  readonly showStartModal = signal(false);
  readonly candidateRubricVersionId = signal('');
  readonly source = signal<ShadowRunSource>('TUTOR_CONVERSATIONS');
  readonly goldenSetVersionId = signal('');
  readonly sampleSize = signal(100);
  readonly divergenceThreshold = signal(10);

  readonly sourceOptions: GenericSelectOption[] = [
    { value: 'TUTOR_CONVERSATIONS', label: 'Conversaciones del tutor' },
    { value: 'GOLDEN_SET', label: 'Golden set' }
  ];

  readonly runColumns: GenericTableColumn[] = [
    { key: 'id', header: 'ID' },
    { key: 'state', header: 'Estado' },
    { key: 'source', header: 'Fuente' },
    { key: 'candidate', header: 'Rúbrica Candidata' },
    { key: 'baseline', header: 'Baseline' },
    { key: 'samples', header: 'Muestras' },
    { key: 'progress', header: 'Progreso' },
    { key: 'recommendation', header: 'Recomendación' }
  ];

  readonly runRows = computed<GenericTableRow[]>(() =>
    this.shadowRuns().map((run) => ({
      id: run.id,
      state: run.state,
      source: run.source,
      candidate: run.candidateRubricVersionId,
      baseline: run.baselineRubricVersionId,
      samples: run.sampleSize,
      progress: `${run.progress}%`,
      hasSummary: run.summary !== null,
      recommendation: run.summary?.recommendation ?? null,
      mae: run.summary?.mae ?? null,
      failureCode: run.failureCode ?? null
    }))
  );

  runStateTone(state: unknown): Tone {
    switch (state) {
      case 'COMPLETED':
        return 'success';
      case 'RUNNING':
        return 'primary';
      case 'FAILED':
        return 'danger';
      default:
        return 'neutral';
    }
  }

  onSourceChange(value: string): void {
    this.source.set(value as ShadowRunSource);
    if (value !== 'GOLDEN_SET') {
      this.goldenSetVersionId.set('');
    }
  }

  onStartShadowRun(): void {
    const candidateRubricVersionId = this.candidateRubricVersionId().trim();
    if (!candidateRubricVersionId) return;

    const goldenSetVersionId = this.goldenSetVersionId().trim();
    const request: StartShadowRunRequest = {
      candidateRubricVersionId,
      source: this.source(),
      sampleSize: this.sampleSize(),
      divergenceThreshold: this.divergenceThreshold(),
      ...(this.source() === 'GOLDEN_SET' && goldenSetVersionId.length > 0
        ? { goldenSetVersionId }
        : {})
    };

    void this.store.startShadowRun(request).then(() => {
      this.showStartModal.set(false);
      this.candidateRubricVersionId.set('');
      this.goldenSetVersionId.set('');
    });
  }

  goBack(): void {
    void this.router.navigate(['/models']);
  }
}
