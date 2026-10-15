import { Pipe, type PipeTransform } from '@angular/core';

import type { CalibrationRunState } from '../models/api.models';

/** Etiquetas humanas para la máquina de estados de corridas. */
const RUN_STATE_LABELS: Readonly<Record<CalibrationRunState, string>> = Object.freeze({
  QUEUED: 'En cola',
  RUNNING: 'En ejecución',
  PASSED: 'Aprobada',
  FAILED: 'Fallida',
  CANCELLED: 'Cancelada'
});

/** Traduce un estado de corrida a su etiqueta en español. */
@Pipe({ name: 'runState', standalone: true })
export class RunStatePipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    if (value === null || value === undefined || value.length === 0) {
      return 'Desconocido';
    }
    return (RUN_STATE_LABELS as Readonly<Record<string, string>>)[value] ?? value;
  }
}
