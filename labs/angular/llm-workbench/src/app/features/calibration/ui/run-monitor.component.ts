import { GenericBadge, GenericButton, GenericCallout, GenericProgress, GenericSpinner } from '@2026-p4-fe/ui';

import {
  ChangeDetectionStrategy,
  Component,
  OnChanges,
  OnDestroy,
  computed,
  inject,
  input,
  output,
  signal
} from '@angular/core';
import { finalize, type Subscription } from 'rxjs';

import type { CalibrationRunState } from '../../../shared/models/api.models';
import { CalibrationStore } from '../data-access/calibration-store';
import { RunTimelineComponent } from './run-timeline.component';

/** Intervalo base de sondeo mientras la corrida está en curso. */
export const DEFAULT_POLL_INTERVAL_MS = 1500;

/**
 * Progreso sintético (0–100) por estado.
 *
 * El contrato `CalibrationRun` no expone un porcentaje numérico: se deriva del
 * estado para alimentar la barra visual. `PASSED`/`FAILED`/`CANCELLED` se
 * consideran completos (100).
 */
export function progressPercentFor(state: CalibrationRunState | null, progress?: number | null): number {
  const real = typeof progress === 'number' ? Math.min(100, Math.max(0, progress)) : null;
  switch (state) {
    case 'QUEUED':
      return real ?? 15;
    case 'RUNNING':
      return real ?? 65;
    case 'PASSED':
      return 100;
    case 'FAILED':
    case 'CANCELLED':
      return real ?? 100;
    default:
      return 0;
  }
}

/** Código con el que el backend marca una corrida que terminó pero no alcanzó la precisión requerida. */
export const ACCURACY_NOT_MET_CODE = 'PAR14_NOT_MET';

/**
 * Monitor de una corrida de calibración en tiempo real.
 *
 * Sondea `GET /courses/{id}/calibrations/{runId}` con el helper `pollRun` del
 * `CalibrationStore` hasta alcanzar un estado terminal, mostrando el timeline,
 * el detalle de falla y el acceso al modal de activación.
 *
 * Regla inviolable D-155/D-156: **no** se ofrece cancelar la corrida ni un
 * reintento automático; el backend no expone esas operaciones.
 */
@Component({
  selector: 'wb-run-monitor',
  standalone: true,
  imports: [RunTimelineComponent, GenericBadge, GenericButton, GenericCallout, GenericProgress, GenericSpinner],
  templateUrl: './run-monitor.component.html',
  styleUrl: './run-monitor.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RunMonitorComponent implements OnChanges, OnDestroy {
  private readonly store = inject(CalibrationStore);
  private subscription: Subscription | null = null;

  readonly courseId = input('');
  readonly runId = input('');
  readonly pollIntervalMs = input(DEFAULT_POLL_INTERVAL_MS);

  /** Solicita abrir el modal de activación (sólo disponible en `PASSED`). */
  readonly activate = output();

  readonly run = this.store.currentRun;
  readonly state = computed<CalibrationRunState | null>(() => this.run()?.state ?? null);
  readonly isTerminal = this.store.isTerminal;
  readonly canActivate = this.store.canActivate;
  readonly isFailed = computed(() => this.state() === 'FAILED');
  /** La corrida terminó bien pero el modelo no alcanzó la precisión requerida: no es un error técnico. */
  readonly accuracyNotMet = computed(
    () => this.state() === 'FAILED' && this.run()?.failureCode === ACCURACY_NOT_MET_CODE
  );
  /** Falla técnica (proveedor, formato, cuota…): distinta de no alcanzar la precisión. */
  readonly technicalFailure = computed(() => this.isFailed() && !this.accuracyNotMet());
  readonly isPassed = computed(() => this.state() === 'PASSED');
  readonly failureReason = computed(() => this.run()?.failureReason ?? null);
  readonly failureDetail = computed(() => this.run()?.failureDetail ?? null);
  /** Estado a mostrar en la insignia: una corrida que terminó sin alcanzar la precisión es "No aprobada", no "Fallida". */
  readonly badgeState = computed<string | null>(() => (this.accuracyNotMet() ? 'NOT_APPROVED' : this.state()));
  readonly badgeLabel = computed(() => {
    const labels: Readonly<Record<string, string>> = { QUEUED: 'En cola', RUNNING: 'En ejecución', PASSED: 'Aprobada', FAILED: 'Fallida', CANCELLED: 'Cancelada', NOT_APPROVED: 'No aprobada' };
    const state = this.badgeState();
    return state === null ? 'Desconocido' : labels[state] ?? state;
  });
  readonly badgeTone = computed(() => {
    switch (this.badgeState()) {
      case 'PASSED': return 'success';
      case 'FAILED': return 'danger';
      case 'RUNNING': return 'gold';
      case 'QUEUED': return 'secondary';
      case 'NOT_APPROVED': return 'gold';
      default: return 'neutral';
    }
  });
  /** Último momento conocido de la corrida: cuando terminó, o la última actualización. */
  readonly lastChangeAt = computed(() => this.run()?.finishedAt ?? this.run()?.updatedAt ?? null);
  readonly progressPercent = computed(() => progressPercentFor(this.state(), this.run()?.progress));
  readonly polling = signal(false);
  readonly loading = this.store.loading;
  readonly problem = this.store.error;

  ngOnChanges(): void {
    this.stopMonitoring();
    this.startMonitoring(this.courseId(), this.runId(), this.pollIntervalMs());
  }

  /**
   * Arranca el sondeo progresivo una sola vez por componente. Es idempotente:
   * si ya hay un sondeo activo o faltan los ids, no hace nada.
   */
  startMonitoring(
    courseId: string,
    runId: string,
    intervalMs: number = DEFAULT_POLL_INTERVAL_MS
  ): void {
    if (courseId.length === 0 || runId.length === 0 || this.subscription !== null) {
      return;
    }
    this.polling.set(true);
    this.subscription = this.store
      .pollRun(courseId, runId, intervalMs)
      .pipe(
        finalize(() => {
          this.polling.set(false);
        })
      )
      .subscribe({
        complete: () => {
          this.subscription = null;
        }
      });
  }

  /** Detiene el sondeo local (no cancela la corrida en el backend). */
  stopMonitoring(): void {
    this.subscription?.unsubscribe();
    this.subscription = null;
    this.polling.set(false);
  }

  /** Fuerzo manual de un refresco puntual del estado (no es reintento automático). */
  refresh(): void {
    const courseId = this.courseId();
    const runId = this.runId();
    if (courseId.length === 0 || runId.length === 0) {
      return;
    }
    this.store.loadCurrentRun(courseId, runId).subscribe({ error: () => undefined });
  }

  requestActivation(): void {
    this.activate.emit();
  }

  ngOnDestroy(): void {
    this.stopMonitoring();
  }
}
