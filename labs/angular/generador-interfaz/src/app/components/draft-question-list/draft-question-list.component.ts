import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { GenericBadge, GenericButton, GenericEmptyState } from '@2026-p4-fe/ui';
import {
  DraftQuestion,
  QuestionActionResult,
  QuestionEditionPayload,
  QuestionReviewStatus,
} from '../../models/generator.models';
import { DraftQuestionCardComponent } from '../draft-question-card/draft-question-card.component';

export type QuestionFilterTab = 'ALL' | 'PENDING' | 'APPROVED' | 'DISCARDED';

/**
 * Componente standalone para listar y filtrar el conjunto de preguntas del borrador.
 * Permite filtrar por estado de revisión (TODAS, PENDING, APPROVED, DISCARDED)
 * y propaga los eventos de cada tarjeta de pregunta hacia el contenedor.
 */
@Component({
  selector: 'app-draft-question-list',
  standalone: true,
  imports: [DraftQuestionCardComponent, GenericButton, GenericBadge, GenericEmptyState],
  templateUrl: './draft-question-list.component.html',
  styleUrl: './draft-question-list.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftQuestionListComponent {
  /** Colección completa de preguntas del borrador. */
  readonly questions = input.required<DraftQuestion[]>();

  /** Si la edición está bloqueada en todo el borrador (ej. ya aprobado). */
  readonly disabled = input<boolean>(false);

  /** ID de la pregunta con mutación o regeneración en curso, o null. */
  readonly actionInProgressId = input<string | null>(null);

  /** Mapa de resultados y feedback por ID de pregunta. */
  readonly resultsMap = input<Record<string, QuestionActionResult>>({});

  /** Emite al guardar una pregunta. */
  readonly saveEdition = output<{ questionId: string; payload: QuestionEditionPayload }>();

  /** Emite al cambiar estado de revisión de una pregunta. */
  readonly changeReviewStatus = output<{ questionId: string; status: QuestionReviewStatus }>();

  /** Emite al solicitar regenerar una pregunta. */
  readonly regenerate = output<string>();

  // Filtro activo por pestaña
  readonly activeFilter = signal<QuestionFilterTab>('ALL');

  readonly filteredQuestions = computed(() => {
    const list = this.questions();
    const filter = this.activeFilter();

    if (filter === 'ALL') return list;
    return list.filter(q => q.review_status === filter);
  });

  getResultFor(questionId: string): QuestionActionResult | null {
    return this.resultsMap()[questionId] ?? null;
  }
}
