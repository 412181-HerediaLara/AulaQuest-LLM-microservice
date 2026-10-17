import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { ArcadeTone, GenericBadge } from '@2026-p4-fe/ui';
import { WorkState } from '../../models/evaluador.models';

/** Texto y tono por estado. */
const LOOK: Record<WorkState, { tone: ArcadeTone; text: string }> = {
  idle: { tone: 'neutral', text: 'sin ejecutar' },
  running: { tone: 'cyan', text: 'ejecutando…' },
  ok: { tone: 'green', text: '✔ anda' },
  fail: { tone: 'red', text: '✘ falla' },
};

/**
 * Estado de un trabajo (escenario, publicación, lectura). Pieza compartida entre demos: recibe
 * el estado y, opcionalmente, un texto propio. Se anuncia con `role="status"`.
 */
@Component({
  selector: 'app-work-status-badge',
  standalone: true,
  imports: [GenericBadge],
  templateUrl: './work-status-badge.component.html',
  styleUrl: './work-status-badge.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkStatusBadgeComponent {
  /** Estado del trabajo. */
  readonly state = input.required<WorkState>();
  /** Texto propio; si no se da, el del estado. */
  readonly label = input<string | null>(null);

  readonly tone = computed(() => LOOK[this.state()].tone);
  readonly text = computed(() => this.label() ?? LOOK[this.state()].text);
}
