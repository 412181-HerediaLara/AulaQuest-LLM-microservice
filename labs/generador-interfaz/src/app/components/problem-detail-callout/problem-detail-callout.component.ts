import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ArcadeTone, GenericButton, GenericCallout } from '@2026-p4-fe/ui';
import { ProblemDetail } from '../../models/generator.models';

/**
 * Componente standalone para presentar errores del servicio bajo el estándar RFC 7807 (Problem Details).
 * Formatea violaciones de validación, tiempos de espera (429) e IDs pendientes sin filtrar datos sensibles.
 */
@Component({
  selector: 'app-problem-detail-callout',
  standalone: true,
  imports: [GenericCallout, GenericButton],
  templateUrl: './problem-detail-callout.component.html',
  styleUrl: './problem-detail-callout.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ProblemDetailCalloutComponent {
  /** Objeto ProblemDetail o mensaje de texto plano devuelto por el Gateway o servicio. */
  readonly problem = input<ProblemDetail | string | null>(null);

  /** Título personalizado para el banner. Si no se provee, se infiere del status o title del problema. */
  readonly customTitle = input<string | null>(null);

  /** Tono visual del callout (por defecto 'red'). */
  readonly tone = input<ArcadeTone>('red');

  /** Si permite desplegar el JSON crudo para depuración técnica. */
  readonly allowRawInspection = input<boolean>(true);

  /** Emite cuando el usuario solicita cerrar el callout. */
  readonly dismiss = output<void>();

  readonly displayTitle = computed(() => {
    const custom = this.customTitle();
    if (custom) return custom;
    const p = this.problem();
    if (!p) return 'Error';
    if (typeof p === 'string') return 'Notificación de error';
    if (p.status) return `HTTP ${p.status} — ${p.title ?? 'Error en la operación'}`;
    return p.title ?? 'Error en la operación';
  });

  readonly displayDetail = computed(() => {
    const p = this.problem();
    if (!p) return '';
    if (typeof p === 'string') return p;
    return p.detail ?? p.error ?? '';
  });

  readonly violations = computed(() => {
    const p = this.problem();
    if (!p || typeof p === 'string') return [];
    return p.violations ?? [];
  });

  readonly pendingQuestionIds = computed(() => {
    const p = this.problem();
    if (!p || typeof p === 'string') return [];
    return p.pending_question_ids ?? [];
  });

  readonly retryAfter = computed(() => {
    const p = this.problem();
    if (!p || typeof p === 'string') return null;
    const seconds = p.retry_after ?? p.retryAfter;
    return seconds != null ? `${seconds} s` : null;
  });

  readonly rawJson = computed(() => {
    const p = this.problem();
    if (!p || typeof p === 'string') return null;
    return JSON.stringify(p, null, 2);
  });
}
