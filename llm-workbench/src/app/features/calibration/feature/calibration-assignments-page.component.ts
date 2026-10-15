import { ChangeDetectionStrategy, Component, signal } from '@angular/core';

import { AssignmentsPanelComponent } from '../ui/assignments-panel.component';
import { PendingEvaluationsComponent } from '../ui/pending-evaluations.component';

/**
 * Página unificada de Asignaciones de Calibración y Evaluaciones Pendientes.
 *
 * Muestra qué desafío está regido por la calibración de curso o un overlay,
 * y lista las entregas de alumnos bloqueadas en espera de calibración activa.
 */
@Component({
  selector: 'wb-calibration-assignments-page',
  standalone: true,
  imports: [AssignmentsPanelComponent, PendingEvaluationsComponent],
  templateUrl: './calibration-assignments-page.component.html',
  styleUrl: './calibration-assignments-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationAssignmentsPageComponent {
  readonly title = signal('Asignaciones & Evaluaciones Pendientes');
}
