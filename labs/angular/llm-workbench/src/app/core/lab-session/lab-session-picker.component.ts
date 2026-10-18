import {
  ChangeDetectionStrategy,
  Component,
  inject,
} from '@angular/core';
import { GenericSelect, type GenericSelectOption } from '@2026-p4-fe/ui';

import { LAB_PERSONAS } from './lab-session.model';
import { LabSessionService } from './lab-session.service';

/**
 * Selector de sesión de laboratorio: elige la persona (Admin de plataforma,
 * Profesor, Gestor académico o Profesor solo lectura) que el Gateway usa para
 * identificar las peticiones. Reemplaza al antiguo selector de actor.
 */
@Component({
  selector: 'wb-lab-session-picker',
  imports: [GenericSelect],
  templateUrl: './lab-session-picker.component.html',
  styleUrl: './lab-session-picker.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class LabSessionPickerComponent {
  readonly session = inject(LabSessionService);
  readonly personaOptions: GenericSelectOption[] = LAB_PERSONAS.map(({ id, label }) => ({
    value: id,
    label
  }));

  onPersonaChange(personaId: string): void {
    if (personaId === '') {
      this.session.logout();
      return;
    }
    this.session.login(personaId);
  }
}
