import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericCard } from '@2026-p4-fe/ui';
import { HttpExchange, RelatedRead } from '../../models/evaluador.models';

/** Tarjeta de una lectura de solo consulta con su última respuesta. */
@Component({
  selector: 'app-related-read-card',
  standalone: true,
  imports: [GenericCard, GenericBadge],
  templateUrl: './related-read-card.component.html',
  styleUrl: './related-read-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RelatedReadCardComponent {
  /** Qué se consulta y por qué. */
  readonly read = input.required<RelatedRead>();
  /** Última respuesta; null si todavía no se consultó. */
  readonly exchange = input<HttpExchange | null>(null);

  readonly verdict = computed<{ tone: ArcadeTone; text: string }>(() => {
    const status = this.exchange()?.status;
    if (status === undefined) {
      return { tone: 'neutral', text: 'sin consultar' };
    }
    if (status === 200) {
      return { tone: 'green', text: 'HTTP 200' };
    }
    if (status === 404) {
      return { tone: 'gold', text: 'no hay datos (404)' };
    }
    return { tone: 'red', text: status ? `revisar (HTTP ${status})` : 'sin conexión' };
  });

  readonly body = computed(() => {
    const body = this.exchange()?.body;
    if (body === undefined || body === null) {
      return 'sin consultar';
    }
    return typeof body === 'string' ? body : JSON.stringify(body, null, 2);
  });
}
