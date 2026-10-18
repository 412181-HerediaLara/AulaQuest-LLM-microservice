import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { GenericStepper } from '@2026-p4-fe/ui';

import type { CalibrationRunState } from '../../../shared/models/api.models';
import { DateEsPipe } from '../../../shared/pipes/date-es.pipe';

/** Identificador estable de cada hito de la línea de tiempo. */
export type TimelineStepKey = 'QUEUED' | 'RUNNING' | 'RESULT';

/** Tono visual de un hito, alineado con `StatusBadgeComponent`. */
export type TimelineTone = 'info' | 'running' | 'success' | 'danger' | 'warning' | 'neutral';

export interface TimelineStep {
  readonly key: TimelineStepKey;
  readonly label: string;
  readonly tone: TimelineTone;
  readonly reached: boolean;
  readonly current: boolean;
}

/**
 * Etiqueta del hito de desenlace. `QUEUED` y `RUNNING` no son desenlaces, por
 * eso caen al texto genérico "Resultado".
 */
function resultLabelFor(state: CalibrationRunState | null): string {
  if (state === 'PASSED') {
    return 'Aprobada';
  }
  if (state === 'FAILED') {
    return 'Fallida';
  }
  if (state === 'CANCELLED') {
    return 'Cancelada';
  }
  return 'Resultado';
}

function resultToneFor(state: CalibrationRunState | null): TimelineTone {
  if (state === 'PASSED') {
    return 'success';
  }
  if (state === 'FAILED') {
    return 'danger';
  }
  return 'neutral';
}

/** Índice del hito activo: 0 encolada, 1 corriendo, 2 desenlace. */
function activeIndexFor(state: CalibrationRunState | null): number {
  if (state === null) {
    return -1;
  }
  if (state === 'QUEUED') {
    return 0;
  }
  if (state === 'RUNNING') {
    return 1;
  }
  return 2;
}

/**
 * Construye los tres hitos del ciclo de vida (`QUEUED → RUNNING → desenlace`).
 *
 * Función pura exportada para poder testear la máquina visual sin renderizar.
 */
export function timelineSteps(
  state: CalibrationRunState | null,
  notApproved = false
): readonly TimelineStep[] {
  const activeIndex = activeIndexFor(state);
  const resultTone: TimelineTone = notApproved ? 'warning' : resultToneFor(state);
  const definition: readonly { key: TimelineStepKey; label: string; tone: TimelineTone }[] = [
    { key: 'QUEUED', label: 'En cola', tone: 'info' },
    { key: 'RUNNING', label: 'En ejecución', tone: 'running' },
    { key: 'RESULT', label: notApproved ? 'No aprobada' : resultLabelFor(state), tone: resultTone }
  ];
  return definition.map((step, index) => ({
    key: step.key,
    label: step.label,
    tone: step.tone,
    reached: activeIndex >= index,
    current: activeIndex === index
  }));
}

/** Formatea una duración en milisegundos a `Xm Ys` / `Xs`. */
export function formatDuration(ms: number): string {
  if (!Number.isFinite(ms) || ms <= 0) {
    return '0s';
  }
  const totalSeconds = Math.floor(ms / 1000);
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return minutes > 0 ? `${String(minutes)}m ${String(seconds)}s` : `${String(seconds)}s`;
}

/**
 * Línea de tiempo presentacional de una corrida de calibración.
 *
 * Ilustra `QUEUED → RUNNING → PASSED|FAILED|CANCELLED`, las marcas temporales
 * (`createdAt` y el último cambio) y la duración total transcurrida. No tiene estado
 * propio ni conoce el store: recibe la corrida ya proyectada.
 */
@Component({
  selector: 'wb-run-timeline',
  standalone: true,
  imports: [DateEsPipe, GenericStepper],
  templateUrl: './run-timeline.component.html',
  styleUrl: './run-timeline.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RunTimelineComponent {
  readonly state = input<CalibrationRunState | null>(null);
  readonly createdAt = input<string | null>(null);
  readonly updatedAt = input<string | null>(null);

  /** La corrida terminó bien pero el modelo no alcanzó la precisión: se muestra como "No aprobada", no como falla. */
  readonly notApproved = input(false);

  readonly steps = computed(() => timelineSteps(this.state(), this.notApproved()));
  readonly kitSteps = computed(() => this.steps().map((step) => ({ id: step.key, label: step.label, locked: true })));
  readonly currentIndex = computed(() => activeIndexFor(this.state()));

  /** Duración transcurrida en milisegundos (`updatedAt - createdAt`). */
  readonly elapsedMs = computed(() => {
    const created = this.createdAt();
    if (created === null) {
      return 0;
    }
    const updated = this.updatedAt() ?? created;
    const start = Date.parse(created);
    const end = Date.parse(updated);
    if (Number.isNaN(start) || Number.isNaN(end) || end < start) {
      return 0;
    }
    return end - start;
  });

  readonly elapsedLabel = computed(() => formatDuration(this.elapsedMs()));
}
