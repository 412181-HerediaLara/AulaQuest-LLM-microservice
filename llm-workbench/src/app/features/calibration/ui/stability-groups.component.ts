import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { GenericBadge, GenericCallout, GenericEmptyState, GenericSpinner } from '@2026-p4-fe/ui';

import { DateEsPipe } from '../../../shared/pipes/date-es.pipe';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationRun, StabilityGroup } from '../models/calibration.models';

/** Dispersión considerada estable (`maeSpread <= 1`). */
export const SPREAD_STABLE_MAX = 1;
/** Dispersión considerada tolerable (`maeSpread <= 2.5`). */
export const SPREAD_WARNING_MAX = 2.5;
/** Tope de la escala visual de dispersión. */
export const SPREAD_SCALE_MAX = 5;

export type SpreadTone = 'success' | 'warning' | 'danger';

/** Tono de semáforo para la dispersión de MAE de un grupo. */
export function spreadTone(spread: number): SpreadTone {
  if (spread <= SPREAD_STABLE_MAX) {
    return 'success';
  }
  if (spread <= SPREAD_WARNING_MAX) {
    return 'warning';
  }
  return 'danger';
}

/** Porcentaje de la barra de dispersión sobre la escala visual. */
export function spreadPercent(spread: number): number {
  if (!Number.isFinite(spread) || spread <= 0) {
    return 0;
  }
  return Math.min(100, (spread / SPREAD_SCALE_MAX) * 100);
}

export interface StabilityGroupView {
  readonly groupKey: string;
  readonly maeSpread: number;
  readonly runCount: number;
  readonly tone: SpreadTone;
  readonly stable: boolean;
  readonly spreadPercent: number;
  readonly runs: readonly CalibrationRun[];
}

/** Proyecta un `StabilityGroup` de dominio a su view-model de presentación. */
export function toGroupView(group: StabilityGroup): StabilityGroupView {
  return {
    groupKey: group.groupKey,
    maeSpread: group.maeSpread,
    runCount: group.runs.length,
    tone: spreadTone(group.maeSpread),
    stable: group.maeSpread <= SPREAD_STABLE_MAX,
    spreadPercent: spreadPercent(group.maeSpread),
    runs: group.runs
  };
}

/**
 * Agrupación de estabilidad de corridas comparables.
 *
 * Consume `GET /courses/{id}/calibrations/stability-groups` a través del
 * `CalibrationStore` y muestra la dispersión de MAE (`maeSpread`) para detectar
 * variabilidad entre modelos o versiones. No ofrece acciones sobre la corrida.
 */
@Component({
  selector: 'wb-stability-groups',
  standalone: true,
  imports: [GenericEmptyState, GenericCallout, GenericBadge, GenericSpinner, DateEsPipe],
  templateUrl: './stability-groups.component.html',
  styleUrl: './stability-groups.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class StabilityGroupsComponent {
  private readonly store = inject(CalibrationStore);

  readonly loading = this.store.loading;
  readonly problem = this.store.error;
  readonly groups = this.store.stabilityGroups;

  readonly hasGroups = computed(() => this.groups().length > 0);
  readonly groupCount = computed(() => this.groups().length);
  readonly groupViews = computed<readonly StabilityGroupView[]>(() =>
    this.groups().map(toGroupView)
  );

  statusLabel(state: string): string {
    const labels: Readonly<Record<string, string>> = { QUEUED: 'En cola', RUNNING: 'En ejecución', PASSED: 'Aprobada', FAILED: 'Fallida', CANCELLED: 'Cancelada' };
    return labels[state] ?? state;
  }

  /** Identificador corto de la corrida; el completo queda en el tooltip. */
  shortId(id: string): string {
    return id.slice(0, 8);
  }

  /** Carga los grupos de estabilidad del curso (idempotente, sin estado propio). */
  load(courseId: string): void {
    if (courseId.length === 0) {
      return;
    }
    this.store.loadStabilityGroups(courseId).subscribe({ error: () => undefined });
  }
}
