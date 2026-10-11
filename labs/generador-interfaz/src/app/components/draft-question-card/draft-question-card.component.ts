import { ChangeDetectionStrategy, Component, computed, effect, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ArcadeTone, GenericBadge, GenericButton, GenericCard, GenericSpinner } from '@2026-p4-fe/ui';
import {
  DraftQuestion,
  QuestionActionResult,
  QuestionEditionPayload,
  QuestionReviewStatus,
} from '../../models/generator.models';

/**
 * Componente standalone para visualizar y editar una pregunta del borrador.
 * Presenta el enunciado, opciones/respuesta, fragmento fuente del RAG,
 * banderas de regeneración y acciones para guardar cambios o aprobar/descartar.
 */
@Component({
  selector: 'app-draft-question-card',
  standalone: true,
  imports: [FormsModule, GenericCard, GenericBadge, GenericButton, GenericSpinner],
  templateUrl: './draft-question-card.component.html',
  styleUrl: './draft-question-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftQuestionCardComponent {
  /** Pregunta del borrador a renderizar. */
  readonly question = input.required<DraftQuestion>();

  /** True si la edición está bloqueada (por ejemplo porque el borrador ya fue aprobado). */
  readonly disabled = input<boolean>(false);

  /** True si hay una acción asíncrona en curso sobre esta pregunta específica. */
  readonly actionInProgress = input<boolean>(false);

  /** Mensaje de resultado de la última acción (guardado, revisión, regeneración). */
  readonly lastResult = input<QuestionActionResult | null>(null);

  /** Emite al guardar los cambios locales del enunciado u opciones/respuesta. */
  readonly saveEdition = output<{ questionId: string; payload: QuestionEditionPayload }>();

  /** Emite al cambiar el estado de revisión (APPROVED, DISCARDED, PENDING). */
  readonly changeReviewStatus = output<{ questionId: string; status: QuestionReviewStatus }>();

  /** Emite al solicitar regenerar la pregunta contra el modelo usando el mismo fragmento. */
  readonly regenerate = output<string>();

  // Campos de edición reactivos locales
  readonly statementInput = signal<string>('');
  readonly optionsInput = signal<string>('');
  readonly correctOptionIndexInput = signal<number>(0);
  readonly correctAnswerInput = signal<boolean>(true);
  readonly expectedAnswerInput = signal<string>('');

  constructor() {
    // Sincroniza campos locales cuando cambia la pregunta recibida como input
    effect(() => {
      const q = this.question();
      this.statementInput.set(q.statement);

      if (q.type === 'MULTIPLE_CHOICE') {
        this.optionsInput.set((q.options ?? []).join('\n'));
        this.correctOptionIndexInput.set(q.correct_option_index ?? 0);
      } else if (q.type === 'TRUE_FALSE') {
        this.correctAnswerInput.set(q.correct_answer ?? true);
      } else {
        this.expectedAnswerInput.set(q.expected_answer ?? '');
      }
    });
  }

  readonly reviewStatusTone = computed<ArcadeTone>(() => {
    switch (this.question().review_status) {
      case 'APPROVED':
        return 'green';
      case 'DISCARDED':
        return 'red';
      case 'PENDING':
      default:
        return 'gold';
    }
  });

  onSave(): void {
    const q = this.question();
    const payload: QuestionEditionPayload = {
      statement: this.statementInput().trim(),
    };

    if (q.type === 'MULTIPLE_CHOICE') {
      payload.options = this.optionsInput()
        .split('\n')
        .map(s => s.trim())
        .filter(s => s.length > 0);
      payload.correct_option_index = Number(this.correctOptionIndexInput());
    } else if (q.type === 'TRUE_FALSE') {
      payload.correct_answer = this.correctAnswerInput();
    } else {
      payload.expected_answer = this.expectedAnswerInput().trim();
    }

    this.saveEdition.emit({
      questionId: q.id,
      payload,
    });
  }

  onReview(status: QuestionReviewStatus): void {
    this.changeReviewStatus.emit({
      questionId: this.question().id,
      status,
    });
  }

  onRegenerate(): void {
    this.regenerate.emit(this.question().id);
  }
}
