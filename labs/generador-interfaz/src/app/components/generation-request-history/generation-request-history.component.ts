import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { ArcadeTone, GenericBadge, GenericButton, GenericCard, GenericEmptyState, GenericSpinner } from '@2026-p4-fe/ui';
import { GenerationJobState, GenerationRequestSummary } from '../../models/generator.models';

/**
 * Componente standalone para listar el historial de pedidos de la cohorte.
 * Permite seleccionar un pedido previo para reanudar su sondeo o revisar su borrador.
 */
@Component({
  selector: 'app-generation-request-history',
  standalone: true,
  imports: [GenericCard, GenericBadge, GenericButton, GenericEmptyState, GenericSpinner],
  templateUrl: './generation-request-history.component.html',
  styleUrl: './generation-request-history.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GenerationRequestHistoryListComponent {
  /** Lista de solicitudes devueltas por GET .../generation-requests. */
  readonly requests = input.required<GenerationRequestSummary[]>();

  /** ID de la solicitud actualmente seleccionada, si hay alguna. */
  readonly selectedRequestId = input<string | null>(null);

  /** Indica si la lista está cargando. */
  readonly loading = input<boolean>(false);

  /** Emite al solicitar actualización de la lista. */
  readonly refresh = output<void>();

  /** Emite al seleccionar un pedido para su uso. */
  readonly selectRequest = output<GenerationRequestSummary>();

  toneForState(state: GenerationJobState): ArcadeTone {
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
