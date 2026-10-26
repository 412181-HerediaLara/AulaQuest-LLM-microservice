import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { GenericBadge, GenericButton, GenericCard, GenericTooltip } from '@2026-p4-fe/ui';
import { DocumentReference, GenerationRequestPayload } from '../../models/generator.models';

/**
 * Componente standalone para configurar y enviar pedidos de generación de evaluaciones teóricas.
 * Valida en tiempo real que los porcentajes sumen 100% y que los documentos estén bien formateados.
 */
@Component({
  selector: 'app-generation-request-form',
  standalone: true,
  imports: [FormsModule, GenericCard, GenericButton, GenericBadge, GenericTooltip],
  templateUrl: './generation-request-form.component.html',
  styleUrl: './generation-request-form.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GenerationRequestFormComponent {
  /** Cohorte de curso por defecto (predefinida en el entorno de pruebas/lab). */
  readonly defaultCohortId = input<string>('77777777-7777-7777-7777-777777777777');

  /** Indica si hay un pedido en curso de envío (deshabilita botones). */
  readonly loading = input<boolean>(false);

  /** Emite el payload completo y validado para enviar al backend. */
  readonly submitValid = output<{ cohortId: string; payload: GenerationRequestPayload }>();

  /** Emite para disparar un pedido inválido adrede (para verificar HTTP 400 ProblemDetail). */
  readonly submitInvalid = output<{ cohortId: string }>();

  // Estado reactivo del formulario basado en signals
  readonly cohortId = signal<string>('77777777-7777-7777-7777-777777777777');
  readonly totalQuestions = signal<number>(5);
  readonly focusTopic = signal<string>('');

  // Proporción por tipo de pregunta (%)
  readonly typeMultipleChoice = signal<number>(100);
  readonly typeTrueFalse = signal<number>(0);
  readonly typeShortAnswer = signal<number>(0);
  readonly typeOpenAnswer = signal<number>(0);

  // Proporción por dificultad (%)
  readonly diffEasy = signal<number>(0);
  readonly diffMedium = signal<number>(100);
  readonly diffHard = signal<number>(0);

  // Documentos e instrucciones (usa UUID válido del material.json de demo)
  readonly documentsText = signal<string>('a1000000-0000-0000-0000-000000000001');
  readonly instructions = signal<string>('');

  // Cálculos reactivos de validación
  readonly typeSum = computed(() =>
    this.typeMultipleChoice() + this.typeTrueFalse() + this.typeShortAnswer() + this.typeOpenAnswer(),
  );

  readonly isTypeSumValid = computed(() => this.typeSum() === 100);

  readonly diffSum = computed(() =>
    this.diffEasy() + this.diffMedium() + this.diffHard(),
  );

  readonly isDiffSumValid = computed(() => this.diffSum() === 100);

  readonly parsedDocuments = computed<DocumentReference[]>(() => {
    const lines = this.documentsText().split('\n');
    return lines
      .map(l => l.trim())
      .filter(l => l.length > 0)
      .map(line => {
        const parts = line.split(/[,;\s]+/).filter(Boolean);
        const doc: DocumentReference = { document_id: parts[0] };
        if (parts[1] && !isNaN(Number(parts[1]))) {
          doc.page_from = Number(parts[1]);
        }
        if (parts[2] && !isNaN(Number(parts[2]))) {
          doc.page_to = Number(parts[2]);
        }
        return doc;
      });
  });

  readonly isFormValid = computed(() => {
    return (
      this.cohortId().trim().length > 0 &&
      this.totalQuestions() >= 1 &&
      this.totalQuestions() <= 30 &&
      this.isTypeSumValid() &&
      this.isDiffSumValid() &&
      this.parsedDocuments().length > 0
    );
  });

  onSubmit(): void {
    if (!this.isFormValid() || this.loading()) return;

    const payload: GenerationRequestPayload = {
      kind: 'THEORY',
      total_questions: Number(this.totalQuestions()),
      type_percent: {
        MULTIPLE_CHOICE: Number(this.typeMultipleChoice()),
        TRUE_FALSE: Number(this.typeTrueFalse()),
        SHORT_ANSWER: Number(this.typeShortAnswer()),
        OPEN_ANSWER: Number(this.typeOpenAnswer()),
      },
      difficulty_percent: {
        EASY: Number(this.diffEasy()),
        MEDIUM: Number(this.diffMedium()),
        HARD: Number(this.diffHard()),
      },
      documents: this.parsedDocuments(),
      focus_topic: this.focusTopic().trim() || undefined,
      instructions: this.instructions().trim() || undefined,
    };

    this.submitValid.emit({
      cohortId: this.cohortId().trim(),
      payload,
    });
  }

  onSendInvalid(): void {
    if (this.loading()) return;
    this.submitInvalid.emit({
      cohortId: this.cohortId().trim() || this.defaultCohortId(),
    });
  }
}
