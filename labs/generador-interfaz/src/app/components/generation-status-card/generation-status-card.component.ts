import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericButton, GenericCard, GenericSpinner, GenericStat } from '@2026-p4-fe/ui';
import { GenerationJobState, GenerationRequestStatusView } from '../../models/generator.models';

/**
 * Componente standalone para monitorear el estado del pedido de generación.
 * Muestra el ciclo de vida del trabajo (SUBMITTED -> IN_PROGRESS -> READY / FAILED),
 * intentos consumidos y detalles de error en caso de fallo.
 */
@Component({
  selector: 'app-generation-status-card',
  standalone: true,
  imports: [GenericCard, GenericBadge, GenericSpinner, GenericButton, GenericStat],
  templateUrl: './generation-status-card.component.html',
  styleUrl: './generation-status-card.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GenerationStatusCardComponent {
  /** Vista de estado del pedido devuelta por GET .../generation-requests/{id}. */
  readonly status = input<GenerationRequestStatusView | null>(null);

  /** Indica si el timer de sondeo (polling) está activo. */
  readonly polling = input<boolean>(false);

  /** Segundos transcurridos en el sondeo actual. */
  readonly pollElapsedSeconds = input<number>(0);

  /** Emite para reiniciar o reanudar el sondeo. */
  readonly retryPolling = output<void>();

  /** Emite para detener manualmente el sondeo. */
  readonly stopPolling = output<void>();

  readonly stateTone = computed<ArcadeTone>(() => {
    const s = this.status()?.status;
    return this.toneForState(s);
  });

  toneForState(state: GenerationJobState | undefined): ArcadeTone {
    switch (state) {
      case 'SUBMITTED':
        return 'cyan';
      case 'IN_PROGRESS':
        return 'gold';
      case 'READY':
        return 'green';
      case 'FAILED':
        return 'red';
      default:
        return 'neutral';
    }
  }
}
