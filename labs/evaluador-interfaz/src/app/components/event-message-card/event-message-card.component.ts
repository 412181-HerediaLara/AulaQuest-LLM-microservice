import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericCard } from '@2026-p4-fe/ui';
import { ParsedEvent } from '../../models/evaluador.models';
import { DIMENSIONS, DIMENSION_LABELS, payloadOf } from '../../scenarios/attempt-closed';

/**
 * Tarjeta de un mensaje de `llm.events` (pieza compartida entre demos). Según el tipo muestra el
 * puntaje con sus dimensiones, el motivo de un diferido o de un intento sin nota, o el tamaño de
 * la transcripción, y deja ver el mensaje y sus headers. No hace pedidos: solo presenta.
 */
@Component({
  selector: 'app-event-message-card',
  standalone: true,
  imports: [GenericCard, GenericBadge],
  templateUrl: './event-message-card.component.html',
  styleUrl: './event-message-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class EventMessageCardComponent {
  /** Mensaje ya interpretado. */
  readonly event = input.required<ParsedEvent>();

  readonly payload = computed(() => payloadOf(this.event()));

  readonly tone = computed<ArcadeTone>(() => {
    const type = this.event().type;
    if (type === 'SCORE_CALCULATED') {
      return 'green';
    }
    return type === 'SCORE_DEFERRED' || type === 'SCORE_NOT_EVALUATED' ? 'gold' : 'neutral';
  });

  readonly when = computed(() => new Date(this.event().timestamp).toLocaleTimeString());

  readonly score = computed(() => {
    const value = this.payload()['score'];
    return typeof value === 'number' ? value : null;
  });

  readonly evaluator = computed(() => {
    const evaluator = this.payload()['evaluator'] as { provider?: string; model?: string } | undefined;
    return evaluator ? `${evaluator.provider ?? '?'} · ${evaluator.model ?? '?'}` : '';
  });

  readonly dimensions = computed(() => {
    const values = (this.payload()['dimensions'] as Record<string, number> | undefined) ?? {};
    return DIMENSIONS.map(key => ({ key, label: DIMENSION_LABELS[key], value: values[key] ?? null }));
  });

  readonly reason = computed(() => (this.payload()['reason'] as string | undefined) ?? '—');
  readonly retryFrom = computed(() => (this.payload()['retryFrom'] as string | undefined) ?? '—');

  readonly transcriptSize = computed(() => {
    const transcript = this.payload()['transcript'];
    return Array.isArray(transcript) ? String(transcript.length) : '?';
  });

  readonly raw = computed(() => {
    const event = this.event();
    const body = event.envelope ? JSON.stringify(event.envelope, null, 2) : event.value;
    return JSON.stringify(event.headers, null, 2) + '\n\n' + body;
  });
}
