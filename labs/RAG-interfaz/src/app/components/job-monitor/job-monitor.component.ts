import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import {
  ArcadeTone,
  GenericBadge,
  GenericButton,
  GenericEmptyState,
  GenericSpinner,
  GenericTooltip,
} from '@2026-p4-fe/ui';
import { RagIngestionJobView, RagJobState } from '../../models/rag-dashboard.models';

@Component({
  selector: 'app-job-monitor',
  standalone: true,
  imports: [GenericBadge, GenericButton, GenericEmptyState, GenericSpinner, GenericTooltip],
  templateUrl: './job-monitor.component.html',
  styleUrl: './job-monitor.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class JobMonitorComponent {
  /** Trabajos de ingesta de la cohorte, más recientes primero. */
  readonly jobs = input.required<RagIngestionJobView[]>();

  /** Id del trabajo con reintento en curso, o `null`. */
  readonly retryingId = input<string | null>(null);

  /** Emite el id del trabajo FAILED a reintentar. */
  readonly retry = output<string>();

  toneFor(state: RagJobState): ArcadeTone {
    switch (state) {
      case 'QUEUED':
        return 'cyan';
      case 'RUNNING':
        return 'gold';
      case 'SUCCEEDED':
        return 'green';
      case 'FAILED':
        return 'red';
      case 'DEAD_LETTER':
        return 'neutral';
    }
  }
}
