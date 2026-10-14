import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { GenericButton, GenericCallout } from '@2026-p4-fe/ui';

import { humanMessageFor, type ProblemDetail } from '../http/problem-detail.model';

/**
 * Banner de alerta RFC 7807.
 *
 * Muestra el `status`, el `code`, el `requestId` de correlación y el mensaje
 * humano traducido por `humanMessageFor`. Nunca renderiza stacktraces ni datos
 * sensibles: sólo lo que el backend declaró en el `ProblemDetail`.
 */
@Component({
  selector: 'wb-problem-banner',
  imports: [GenericButton, GenericCallout],
  templateUrl: './problem-banner.component.html',
  styleUrl: './problem-banner.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ProblemBannerComponent {
  readonly problem = input<ProblemDetail | null>(null);
  readonly dismiss = output();

  readonly message = computed(() => humanMessageFor(this.problem()));
  readonly missingReferences = computed(() => this.problem()?.missing_references ?? []);

  focusLabSessionSelector(event: MouseEvent): void {
    event.preventDefault();
    document.getElementById('wb-lab-session-selector')?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }
}
