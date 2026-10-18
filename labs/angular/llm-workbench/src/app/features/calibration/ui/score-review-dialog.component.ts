import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { GenericButton, GenericCallout, GenericDrawer, GenericEmptyState, GenericInput, GenericTextarea } from '@2026-p4-fe/ui';

import type { ChatMessage, ScoreCorrection } from '../../golden-sets/models/golden-set.models';
import type { BehaviorAnchor } from '../../rubrics/models/rubric.models';
import type { MetricRow } from './metrics-table.component';

/** Mínimo de caracteres del motivo: obliga a explicar, no a escribir un trámite. */
export const MIN_REASON_LENGTH = 10;

/** Anclas de una dimensión: qué conducta corresponde a cada nivel de la rúbrica. */
export interface DimensionAnchors {
  readonly low: BehaviorAnchor;
  readonly medium: BehaviorAnchor;
  readonly high: BehaviorAnchor;
}

/** Etiqueta legible del rol de un mensaje, tolerando los dos formatos que circulan. */
export function roleLabel(role: string): string {
  return /^student$/i.test(role) ? 'Estudiante' : 'Tutor';
}

/**
 * Revisión de un puntaje del docente en el que el modelo no coincidió.
 *
 * Muestra la conversación, las anclas de la dimensión y los dos puntajes, para decidir con
 * la evidencia a la vista. Corregir exige un motivo escrito, que queda como justificación
 * del caso. No guarda nada por sí mismo: emite la corrección para que quien lo usa la
 * junte con otras y publique una versión nueva del Golden Set.
 */
@Component({
  selector: 'wb-score-review-dialog',
  standalone: true,
  imports: [FormsModule, GenericButton, GenericCallout, GenericDrawer, GenericEmptyState, GenericInput, GenericTextarea],
  templateUrl: './score-review-dialog.component.html',
  styleUrl: './score-review-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ScoreReviewDialogComponent {
  readonly row = input.required<MetricRow>();
  readonly transcript = input<readonly ChatMessage[]>([]);
  readonly anchors = input<DimensionAnchors | null>(null);

  readonly confirmed = output<ScoreCorrection>();
  readonly cancelled = output();

  readonly newScore = signal<number | null>(null);
  readonly reason = signal('');

  readonly minReasonLength = MIN_REASON_LENGTH;
  readonly roleLabel = roleLabel;

  /** Niveles de la rúbrica, para elegir un puntaje sin tener que recordarlo. */
  readonly levels = computed(() => {
    const anchors = this.anchors();
    return anchors === null
      ? []
      : [
          { name: 'Bajo', anchor: anchors.low },
          { name: 'Medio', anchor: anchors.medium },
          { name: 'Alto', anchor: anchors.high }
        ];
  });

  /** Puntaje elegido: el que escribió el docente, o el actual si todavía no tocó nada. */
  readonly effectiveScore = computed(() => this.newScore() ?? this.row().humanScore);

  readonly scoreError = computed<string | null>(() => {
    const score = this.effectiveScore();
    if (!Number.isInteger(score) || score < 0 || score > 100) {
      return 'El puntaje debe ser un entero entre 0 y 100.';
    }
    if (score === this.row().humanScore) {
      return 'Elegí un puntaje distinto del actual para poder corregirlo.';
    }
    return null;
  });

  readonly reasonError = computed<string | null>(() =>
    this.reason().trim().length >= MIN_REASON_LENGTH
      ? null
      : `Explicá el motivo del cambio (mínimo ${MIN_REASON_LENGTH} caracteres).`
  );

  readonly canConfirm = computed(() => this.scoreError() === null && this.reasonError() === null);

  chooseLevel(score: number): void {
    this.newScore.set(score);
  }

  confirm(): void {
    if (!this.canConfirm()) {
      return;
    }
    const row = this.row();
    this.confirmed.emit({
      caseId: row.caseId,
      dimension: row.subcriterionId,
      from: row.humanScore,
      to: this.effectiveScore(),
      reason: this.reason().trim()
    });
  }

  cancel(): void {
    this.cancelled.emit();
  }
}
