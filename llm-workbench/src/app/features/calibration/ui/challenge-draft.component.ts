import { ChangeDetectionStrategy, Component, inject, input } from '@angular/core';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { CalibrationWizardComponent } from '../feature/calibration-wizard.component';
import type { ChallengeDraftSelection } from '../models/calibration.models';

/** Reusa el asistente global para editar el perfil de un único desafío. */
@Component({
  selector: 'wb-challenge-draft',
  imports: [CalibrationWizardComponent],
  templateUrl: './challenge-draft.component.html',
  styleUrl: './challenge-draft.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ChallengeDraftComponent {
  private readonly context = inject(WorkbenchContextStore);

  readonly challengeId = input.required<string>();
  readonly challengeTitle = input.required<string>();
  readonly inheritedSelection = input.required<ChallengeDraftSelection>();
  readonly courseId = this.context.courseId;
}
