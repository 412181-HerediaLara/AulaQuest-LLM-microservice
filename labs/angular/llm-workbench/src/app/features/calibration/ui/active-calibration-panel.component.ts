import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal
} from '@angular/core';
import { finalize } from 'rxjs';
import { GenericButtonStyle, GenericCallout, GenericEmptyState, GenericSpinner } from '@2026-p4-fe/ui';

import { CalibrationStore } from '../data-access/calibration-store';
import type { ActiveCalibration } from '../models/calibration.models';
import { DateEsPipe } from '../../../shared/pipes/date-es.pipe';

/** Copy del estado amigable cuando el curso no tiene calibración activa. */
export const NO_ACTIVE_CALIBRATION_MESSAGE =
  'Sin calibración activa para este curso. Inicia una calibración desde el Wizard para habilitar la evaluación y subcalibración.';

/** Copy del estado de error de red al consultar la calibración activa. */
export const LOAD_ERROR_MESSAGE =
  'No se pudo consultar la calibración activa del curso. Revisá la conexión e intentá nuevamente.';

/**
 * Panel de la calibración activa de un curso.
 *
 * Consulta `GET /courses/{id}/active-calibration` a través del
 * `CalibrationStore`. Regla clave: un **404** (el curso aún no fue calibrado) NO
 * es un error — se muestra un estado amigable con el siguiente paso sugerido y
 * sin banner rojo. Sólo un fallo real de red/servidor se muestra como error.
 */
@Component({
  selector: 'wb-active-calibration-panel',
  standalone: true,
  imports: [DateEsPipe, GenericButtonStyle, GenericCallout, GenericEmptyState, GenericSpinner],
  templateUrl: './active-calibration-panel.component.html',
  styleUrl: './active-calibration-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ActiveCalibrationPanelComponent {
  private readonly store = inject(CalibrationStore);

  readonly courseId = input('');

  /** El usuario pidió iniciar una calibración desde el Wizard. */
  readonly startRequested = output<string>();

  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly active = signal<ActiveCalibration | null>(null);
  readonly loaded = signal(false);

  readonly emptyMessage = NO_ACTIVE_CALIBRATION_MESSAGE;
  readonly hasActive = computed(() => this.active() !== null);
  readonly hasError = computed(() => this.errorMessage() !== null);

  /** Emite la intención de abrir el Wizard para este curso. */
  goToWizard(courseId = this.courseId()): void {
    this.startRequested.emit(courseId);
  }

  /**
   * Carga la calibración activa; 404 del store/proxy ⇒ `null` = sin activa.
   *
   * El `courseId` puede pasarse explícitamente; por defecto se toma del `input`.
   */
  load(courseId = this.courseId()): void {
    if (this.loading()) {
      return;
    }
    this.errorMessage.set(null);
    this.loading.set(true);

    this.store
      .loadActiveCalibration(courseId)
      .pipe(finalize(() => { this.loading.set(false); }))
      .subscribe({
        next: (active) => {
          this.active.set(active);
          this.loaded.set(true);
        },
        error: () => {
          this.active.set(null);
          this.loaded.set(true);
          this.errorMessage.set(LOAD_ERROR_MESSAGE);
        }
      });
  }
}
