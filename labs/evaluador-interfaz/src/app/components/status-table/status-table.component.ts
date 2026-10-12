import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { ArcadeTone, GenericBadge } from '@2026-p4-fe/ui';
import { StatusRow } from '../../models/evaluador.models';

/** Texto y tono de cada estado. */
const LOOK: Record<StatusRow['state'], { tone: ArcadeTone; text: string }> = {
  anda: { tone: 'green', text: 'Anda' },
  parcial: { tone: 'gold', text: 'Parcial' },
  falta: { tone: 'red', text: 'Falta' },
  doc: { tone: 'cyan', text: 'Doc' },
};

/** Tabla «Estado y pendientes»: qué funcionalidad anda, está a medias o falta. */
@Component({
  selector: 'app-status-table',
  standalone: true,
  imports: [GenericBadge],
  templateUrl: './status-table.component.html',
  styleUrl: './status-table.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class StatusTableComponent {
  /** Filas a mostrar. */
  readonly rows = input<StatusRow[]>([]);

  look(row: StatusRow): { tone: ArcadeTone; text: string } {
    return LOOK[row.state];
  }
}
