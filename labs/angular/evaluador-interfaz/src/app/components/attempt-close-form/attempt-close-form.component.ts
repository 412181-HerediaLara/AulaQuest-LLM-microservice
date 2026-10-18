import { ChangeDetectionStrategy, Component, computed, input, linkedSignal, output, signal } from '@angular/core';
import { GenericButton, GenericCard } from '@2026-p4-fe/ui';
import { AttemptCloseDraft, TranscriptMessage } from '../../models/evaluador.models';

/**
 * Formulario «Probá vos»: arma el cierre de un intento. Valida que la transcripción sea JSON
 * antes de emitir y no publica nada por su cuenta: emite `publish`, `resend` o `newAttempt`.
 * Con `submitting` en true los botones quedan deshabilitados (no se duplica la publicación).
 */
@Component({
  selector: 'app-attempt-close-form',
  standalone: true,
  imports: [GenericCard, GenericButton],
  templateUrl: './attempt-close-form.component.html',
  styleUrl: './attempt-close-form.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AttemptCloseFormComponent {
  /** Id del intento (lo genera la pantalla; solo lectura). */
  readonly attemptId = input.required<string>();
  /** Curso/cohorte inicial. */
  readonly defaultCohort = input<string>('');
  /** Alumno inicial. */
  readonly defaultLearner = input<string>('');
  /** Transcripciones de ejemplo. */
  readonly presets = input<{ label: string; transcript: TranscriptMessage[] }[]>([]);
  /** Hay una publicación en curso. */
  readonly submitting = input<boolean>(false);
  /** Ya se publicó este intento y se puede reenviar el mismo evento. */
  readonly canResend = input<boolean>(false);
  /** Mensaje de estado para el usuario. */
  readonly statusMessage = input<string>('');

  /** Pedido de publicar el cierre. */
  readonly publish = output<AttemptCloseDraft>();
  /** Pedido de reenviar el mismo evento. */
  readonly resend = output<void>();
  /** Pedido de empezar un intento nuevo. */
  readonly newAttempt = output<void>();

  readonly cohort = linkedSignal(() => this.defaultCohort());
  readonly learner = linkedSignal(() => this.defaultLearner());
  readonly transcriptText = linkedSignal(() => pretty(this.presets()[0]?.transcript ?? []));
  readonly jsonError = signal<string | null>(null);
  readonly message = computed(() => this.jsonError() ?? this.statusMessage());

  usePreset(transcript: TranscriptMessage[]): void {
    this.transcriptText.set(pretty(transcript));
    this.jsonError.set(null);
  }

  valueOf(event: Event): string {
    return (event.target as HTMLInputElement | HTMLTextAreaElement).value;
  }

  submit(): void {
    if (this.submitting()) {
      return;
    }
    let transcript: unknown;
    try {
      transcript = JSON.parse(this.transcriptText());
    } catch (error) {
      this.jsonError.set('El transcript no es JSON válido: ' + (error as Error).message);
      return;
    }
    this.jsonError.set(null);
    this.publish.emit({
      attemptId: this.attemptId(),
      courseCohortId: this.cohort().trim(),
      learnerId: this.learner().trim(),
      transcript,
    });
  }

  requestResend(): void {
    if (!this.submitting() && this.canResend()) {
      this.resend.emit();
    }
  }
}

function pretty(value: unknown): string {
  return JSON.stringify(value, null, 2);
}
