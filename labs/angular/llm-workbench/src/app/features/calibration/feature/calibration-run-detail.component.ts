import { GenericButton } from '@2026-p4-fe/ui';
import { ChangeDetectionStrategy, Component, computed, effect, inject, model, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';

import { humanMessageFor, type ProblemDetail } from '../../../core/http/problem-detail.model';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import { GoldenSetCorrectionService } from '../../golden-sets/data-access/golden-set-correction.service';
import type { ChatMessage, ScoreCorrection } from '../../golden-sets/models/golden-set.models';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { ActivationDialogComponent } from '../ui/activation-dialog.component';
import { MetricsTableComponent, dimensionLabel, type MetricRow } from '../ui/metrics-table.component';
import { RunMonitorComponent } from '../ui/run-monitor.component';
import { ScoreReviewDialogComponent, type DimensionAnchors } from '../ui/score-review-dialog.component';

/** Corrección pendiente con lo necesario para mostrarla antes de publicar. */
export interface PendingCorrection extends ScoreCorrection {
  readonly caseNumber: number;
  readonly dimensionLabel: string;
}

const PUBLISH_FAILED_MESSAGE =
  'No se pudo publicar la nueva versión del Golden Set. No se aplicó ningún cambio: podés intentarlo de nuevo.';

/**
 * Página de detalle de una corrida de calibración.
 *
 * Compone el monitor en vivo (polling hasta estado terminal), la tabla de
 * métricas de precisión (cargadas al terminar la corrida) y el diálogo de activación en dos pasos. Es la
 * página enlazada desde el wizard (`started`) y el historial de corridas.
 */
@Component({
  selector: 'wb-calibration-run-detail',
  standalone: true,
  imports: [GenericButton, RunMonitorComponent, MetricsTableComponent, ActivationDialogComponent, ScoreReviewDialogComponent],
  templateUrl: './calibration-run-detail.component.html',
  styleUrl: './calibration-run-detail.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationRunDetailComponent {
  private readonly store = inject(CalibrationStore);
  private readonly goldenSetApi = inject(GoldenSetApiService);
  private readonly rubricApi = inject(RubricApiService);
  private readonly corrections = inject(GoldenSetCorrectionService);
  private readonly router = inject(Router);

  readonly courseId = model('');
  readonly runId = model('');

  readonly metrics = this.store.metrics;
  readonly canActivate = this.store.canActivate;
  readonly currentRun = this.store.currentRun;
  readonly canLoadMetrics = computed(() => {
    const run = this.currentRun();
    return run !== null && (run.state === 'PASSED' || run.state === 'FAILED');
  });

  constructor() {
    // Al terminar la corrida las métricas se cargan solas: no hay que pedirlas con un botón.
    effect(() => {
      if (this.canLoadMetrics() && this.metrics()?.runId !== this.runId()) {
        untracked(() => this.loadMetrics());
      }
    });
  }

  /** Se puede revisar un puntaje cuando la corrida terminó y se conoce el Golden Set que usó. */
  readonly reviewAvailable = computed(() => {
    const run = this.currentRun();
    return run !== null && this.canLoadMetrics() && !!run.goldenSetVersionId;
  });

  readonly reviewing = signal<MetricRow | null>(null);
  readonly reviewTranscript = signal<readonly ChatMessage[]>([]);
  readonly reviewAnchors = signal<DimensionAnchors | null>(null);
  readonly pending = signal<readonly PendingCorrection[]>([]);
  readonly publishing = signal(false);
  readonly correctionError = signal<string | null>(null);

  /** Abre la revisión de una celda y trae la conversación y las anclas para decidir con evidencia. */
  async openReview(row: MetricRow): Promise<void> {
    const run = this.currentRun();
    if (run === null) {
      return;
    }
    this.reviewing.set(row);
    this.reviewTranscript.set([]);
    this.reviewAnchors.set(null);
    const [goldenSet, rubric] = await Promise.all([
      firstValueFrom(this.goldenSetApi.getGoldenSetDetail(run.courseId, run.goldenSetVersionId)).catch(() => null),
      firstValueFrom(this.rubricApi.getRubricDetail(run.courseId, run.rubricVersionId)).catch(() => null)
    ]);
    if (this.reviewing() !== row) {
      return;
    }
    this.reviewTranscript.set(goldenSet?.cases.find((item) => item.id === row.caseId)?.transcript ?? []);
    this.reviewAnchors.set(rubric?.dimensions.find((item) => item.key === row.subcriterionId)?.anchors ?? null);
  }

  closeReview(): void {
    this.reviewing.set(null);
  }

  /** Suma la corrección a las pendientes; si ya había una para esa celda, la reemplaza. */
  addCorrection(correction: ScoreCorrection): void {
    const row = this.reviewing();
    if (row === null) {
      return;
    }
    const item: PendingCorrection = {
      ...correction,
      caseNumber: row.caseNumber,
      dimensionLabel: dimensionLabel(correction.dimension)
    };
    this.pending.update((current) => [
      ...current.filter((other) => !(other.caseId === item.caseId && other.dimension === item.dimension)),
      item
    ]);
    this.correctionError.set(null);
    this.reviewing.set(null);
  }

  removeCorrection(correction: PendingCorrection): void {
    this.pending.update((current) => current.filter((other) => other !== correction));
  }

  /** Publica una versión nueva del Golden Set con las correcciones y abre el asistente listo para recalibrar. */
  async publishAndRecalibrate(): Promise<void> {
    const run = this.currentRun();
    if (run === null || this.pending().length === 0 || this.publishing()) {
      return;
    }
    this.publishing.set(true);
    this.correctionError.set(null);
    try {
      const published = await this.corrections.publishCorrections(
        run.courseId,
        run.goldenSetVersionId,
        this.pending()
      );
      this.pending.set([]);
      await this.router.navigate(['/calibration/courses', run.courseId, 'wizard'], {
        queryParams: { goldenSet: published.versionId, rubric: run.rubricVersionId }
      });
    } catch (error: unknown) {
      const problem = (error as { error?: ProblemDetail }).error;
      this.correctionError.set(
        problem !== undefined && problem !== null && typeof problem === 'object'
          ? humanMessageFor(problem) || PUBLISH_FAILED_MESSAGE
          : PUBLISH_FAILED_MESSAGE
      );
    } finally {
      this.publishing.set(false);
    }
  }

  readonly activationVisible = signal(false);
  readonly activatedRunId = signal<string | null>(null);

  /** Carga las métricas PAR-14 de la corrida monitoreada. */
  loadMetrics(): void {
    const courseId = this.courseId();
    const runId = this.runId();
    if (courseId.length === 0 || runId.length === 0) {
      return;
    }
    this.store.loadMetrics(courseId, runId).subscribe({ error: () => undefined });
  }

  /** Abre el diálogo de activación (disparado por el monitor en `PASSED`). */
  openActivation(): void {
    this.activationVisible.set(true);
  }

  /** Cierra el diálogo de activación sin confirmar. */
  closeActivation(): void {
    this.activationVisible.set(false);
  }

  /** Registra la activación confirmada y cierra el diálogo. */
  onActivated(runId: string): void {
    this.activatedRunId.set(runId);
    this.activationVisible.set(false);
  }
}
