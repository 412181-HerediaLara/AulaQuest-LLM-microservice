import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { GenericBadge, type Tone } from '@2026-p4-fe/ui';

export type StatusTone = 'neutral' | 'info' | 'running' | 'success' | 'danger' | 'warning';

const STATUS_LABELS: Readonly<Record<string, string>> = Object.freeze({
  QUEUED: 'En cola',
  RUNNING: 'En ejecución',
  PASSED: 'Aprobada',
  FAILED: 'Fallida',
  CANCELLED: 'Cancelada',
  NOT_APPROVED: 'No aprobada'
});

const STATUS_TONES: Readonly<Record<string, StatusTone>> = Object.freeze({
  QUEUED: 'info',
  RUNNING: 'running',
  PASSED: 'success',
  FAILED: 'danger',
  CANCELLED: 'neutral',
  NOT_APPROVED: 'warning'
});

/**
 * Badge accesible para los estados de corrida (`QUEUED`, `RUNNING`, `PASSED`,
 * `FAILED`, `CANCELLED`). Estados desconocidos caen a un tono neutro.
 */
@Component({
  selector: 'wb-status-badge',
  imports: [GenericBadge],
  templateUrl: './status-badge.component.html',
  styleUrl: './status-badge.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class StatusBadgeComponent {
  readonly state = input<string | null>(null);

  readonly label = computed(() => {
    const state = this.state();
    if (state === null || state.length === 0) {
      return 'Desconocido';
    }
    return STATUS_LABELS[state] ?? state;
  });

  readonly tone = computed<StatusTone>(() => {
    const state = this.state();
    return state === null ? 'neutral' : STATUS_TONES[state] ?? 'neutral';
  });

  readonly kitTone = computed<Tone>(() => {
    const tone = this.tone();
    // TODO(ui-kit): GenericBadge needs semantic info, warning, and running tones; map to the closest palette tones meanwhile.
    switch (tone) {
      case 'success': return 'success';
      case 'danger': return 'danger';
      case 'neutral': return 'neutral';
      case 'warning':
      case 'running': return 'gold';
      case 'info': return 'secondary';
    }
  });
}
