import {
  ChangeDetectionStrategy,
  Component,
  OnDestroy,
  computed,
  effect,
  inject,
  signal
} from '@angular/core';
import { Subscription } from 'rxjs';
import { GenericBadge, GenericButtonStyle, GenericCallout, GenericEmptyState, GenericSpinner, GenericTable, GenericTableCell, type GenericTableColumn, type GenericTableRow } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { IsoDateTime } from '../../../shared/models/api.models';
import { CalibrationStore } from '../data-access/calibration-store';
import type {
  CalibrationProblem,
  PendingEvaluation
} from '../models/calibration.models';

const MINUTE_MS = 60_000;
const HOUR_MS = 3_600_000;
const DAY_MS = 86_400_000;

/** Fila de presentación de una evaluación diferida pendiente. */
export interface PendingEvaluationRow {
  readonly evaluationId: string;
  readonly evaluationLabel: string;
  readonly challengeId: string;
  readonly challengeLabel: string;
  readonly attemptId: string;
  readonly attemptLabel: string;
  readonly reason: string;
  readonly createdAt: IsoDateTime;
  readonly waitedMs: number;
  readonly waitLabel: string;
}

/**
 * Formatea una espera en milisegundos a una etiqueta humana.
 *
 * Puro y exportado para poder testear todas las ramas de duración sin
 * depender del reloj del sistema.
 */
export function formatWaitDuration(waitedMs: number): string {
  if (!Number.isFinite(waitedMs) || waitedMs < 0) {
    return '—';
  }
  if (waitedMs < MINUTE_MS) {
    return 'menos de 1 min';
  }
  if (waitedMs < HOUR_MS) {
    return `${String(Math.floor(waitedMs / MINUTE_MS))} min`;
  }
  if (waitedMs < DAY_MS) {
    const hours = Math.floor(waitedMs / HOUR_MS);
    const minutes = Math.floor((waitedMs % HOUR_MS) / MINUTE_MS);
    return minutes === 0
      ? `${String(hours)} h`
      : `${String(hours)} h ${String(minutes)} min`;
  }
  return `${String(Math.floor(waitedMs / DAY_MS))} d`;
}

/**
 * Panel de evaluaciones pendientes de resolver.
 *
 * Consume `CalibrationStore.pendingEvaluations()` (alimentado por
 * `GET /courses/{id}/pending-evaluations`) y muestra las entregas encoladas a
 * la espera de una calibración, con el motivo del bloqueo y el tiempo en
 * espera. Carga sus datos al construirse desde el `courseId` del
 * `WorkbenchContextStore`.
 */
@Component({
  selector: 'wb-pending-evaluations',
  standalone: true,
  imports: [GenericBadge, GenericButtonStyle, GenericCallout, GenericEmptyState, GenericSpinner, GenericTable, GenericTableCell],
  templateUrl: './pending-evaluations.component.html',
  styleUrl: './pending-evaluations.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class PendingEvaluationsComponent implements OnDestroy {
  private readonly store = inject(CalibrationStore);
  private readonly context = inject(WorkbenchContextStore);
  private subscriptions = new Subscription();
  private readonly dismissedState = signal(false);
  private readonly nowMsState = signal(Date.now());

  /** Hay una operación en curso. */
  readonly loading = this.store.loading;
  /** Evaluaciones diferidas crudas. */
  readonly pendingEvaluations = this.store.pendingEvaluations;

  /** Error visible (ocultable por el usuario). */
  readonly error = computed<CalibrationProblem | null>(() =>
    this.dismissedState() ? null : this.store.error()
  );

  /** Filas ordenadas por mayor tiempo de espera primero. */
  readonly rows = computed<readonly PendingEvaluationRow[]>(() => {
    const now = this.nowMsState();
    return this.store
      .pendingEvaluations()
      .map((evaluation): PendingEvaluationRow => this.toRow(evaluation, now))
      .sort((a, b): number => b.waitedMs - a.waitedMs);
  });
  readonly tableColumns: GenericTableColumn[] = [
    { key: 'evaluationLabel', header: 'Evaluación' },
    { key: 'challengeLabel', header: 'Asignación' },
    { key: 'attemptLabel', header: 'Intento' },
    { key: 'reason', header: 'Motivo del bloqueo' },
    { key: 'waitLabel', header: 'Tiempo en espera' }
  ];
  readonly tableRows = computed<GenericTableRow[]>(() => this.rows().map((row) => ({ ...row })));

  /** Hay evaluaciones pendientes. */
  readonly hasPending = computed(() => this.store.pendingEvaluations().length > 0);
  /** Cantidad total de evaluaciones pendientes. */
  readonly totalPending = computed(() => this.store.pendingEvaluations().length);
  /** Espera de la evaluación más antigua. */
  readonly longestWaitLabel = computed(() => this.rows()[0]?.waitLabel ?? '—');

  constructor() {
    effect(() => {
      this.context.courseId();
      this.context.mode();
      this.load();
    });
  }

  /** Carga las evaluaciones pendientes del curso actual. */
  load(): void {
    this.subscriptions.unsubscribe();
    this.subscriptions = new Subscription();
    this.dismissedState.set(false);
    this.subscriptions.add(
      this.store.loadPendingEvaluations(this.context.courseId()).subscribe({
        error: () => {
          /* El error ya quedó proyectado en `store.error`. */
        }
      })
    );
  }

  /** Recarga con el reloj actualizado. */
  refresh(): void {
    this.nowMsState.set(Date.now());
    this.load();
  }

  /** Fija el instante de referencia del cálculo de espera (test-friendly). */
  refreshNow(now: number = Date.now()): void {
    this.nowMsState.set(now);
  }

  /** Oculta el banner de error actual. */
  dismissError(): void {
    this.dismissedState.set(true);
  }

  /** Abrevia un UUID para mostrarlo sin romper la tabla. */
  shortId(id: string): string {
    return id.length > 8 ? `${id.slice(0, 8)}…` : id;
  }

  /**
   * El backend real (`PendingEvaluationResponse`) no emite `challengeId` ni
   * `createdAt` directamente: usa `id` (de la evaluación), `assignmentId`
   * (la asignación de calibración que la bloquea) y `queuedAt`. La columna
   * "Asignación" muestra `assignmentId`, no un desafío real.
   */
  private toRow(evaluation: PendingEvaluation, now: number): PendingEvaluationRow {
    const queuedAt = evaluation.queuedAt;
    const createdAtMs = Date.parse(queuedAt);
    const waitedMs = Number.isNaN(createdAtMs) ? 0 : Math.max(0, now - createdAtMs);
    return {
      evaluationId: evaluation.id,
      evaluationLabel: this.shortId(evaluation.id),
      challengeId: evaluation.assignmentId,
      challengeLabel: this.shortId(evaluation.assignmentId),
      attemptId: evaluation.attemptId,
      attemptLabel: this.shortId(evaluation.attemptId),
      reason: evaluation.reason,
      createdAt: queuedAt,
      waitedMs,
      waitLabel: formatWaitDuration(waitedMs)
    };
  }

  ngOnDestroy(): void {
    this.subscriptions.unsubscribe();
  }
}
