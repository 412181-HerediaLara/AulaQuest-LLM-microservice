import { HttpErrorResponse } from '@angular/common/http';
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
import { GenericButtonStyle, GenericCallout, GenericDrawer, GenericStepper, type GenericStep } from '@2026-p4-fe/ui';

import { CalibrationStore } from '../data-access/calibration-store';
import type { ActivationPreview } from '../models/calibration.models';
import { ActivationPreviewComponent } from './activation-preview.component';

/** Paso activo del diálogo de activación. */
export type ActivationStep = 'PREVIEW' | 'CONFIRM';

/** Motivo de un preview inválido/consumido, para el aviso de recuperación. */
export type PreviewInvalidReason = 'conflict' | 'network';

/** Copy del aviso cuando el backend responde 409 (token consumido/expirado). */
export const CONFLICT_MESSAGE =
  'El preview expiró o la calibración activa cambió mientras lo revisabas. Volvé a generar el preview para continuar.';

/** Copy del aviso cuando el preview falla por red/servidor. */
export const NETWORK_MESSAGE =
  'No se pudo generar el preview de activación. Revisá la conexión e intentá nuevamente.';

/** Aviso amigable para el 404 de calibración activa del curso. */
export const NO_ACTIVE_CALIBRATION_MESSAGE =
  'Sin calibración activa para este curso. Inicia una calibración desde el Wizard para habilitar la evaluación y subcalibración.';

/**
 * Diálogo de activación en 2 pasos.
 *
 * Paso 1 (`PREVIEW`): pide el `ActivationPreview` al store y muestra el desglose
 * migrable/bloqueado. Paso 2 (`CONFIRM`): confirma la migración con el
 * `previewToken` y los desafíos elegidos.
 *
 * Si el backend responde **409** (el token se consumió porque la calibración
 * activa cambió durante la revisión), el diálogo avisa y vuelve al Paso 1 para
 * regenerar el preview. El 404 de `activate` (el curso aún no tiene calibración
 * activa — precondición) se traduce al copy amigable de "Sin calibración activa".
 */
@Component({
  selector: 'wb-activation-dialog',
  standalone: true,
  imports: [ActivationPreviewComponent, GenericButtonStyle, GenericCallout, GenericDrawer, GenericStepper],
  templateUrl: './activation-dialog.component.html',
  styleUrl: './activation-dialog.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ActivationDialogComponent {
  private readonly store = inject(CalibrationStore);

  readonly courseId = input('');
  readonly runId = input('');
  readonly visible = input(true);

  /** Activación confirmada con éxito (emite el `runId` activado). */
  readonly activated = output<string>();
  /** El usuario cerró/canceló el diálogo. */
  readonly closed = output();

  readonly step = signal<ActivationStep>('PREVIEW');
  readonly preview = signal<ActivationPreview | null>(null);
  readonly selectedIds = signal<readonly string[]>([]);
  readonly submitting = signal(false);
  readonly loadingPreview = signal(false);
  readonly conflictMessage = signal<string | null>(null);
  readonly errorMessage = signal<string | null>(null);

  readonly isConflict = computed(() => this.conflictMessage() !== null);
  readonly selectionCount = computed(() => this.selectedIds().length);
  readonly canConfirm = computed(
    () => this.preview() !== null && !this.loadingPreview() && !this.submitting()
  );
  readonly kitSteps = computed<GenericStep[]>(() => [
    { id: 'preview', label: 'Preview' },
    { id: 'confirm', label: 'Confirmación' }
  ]);

  /** Cierra y resetea el diálogo. */
  close(): void {
    this.closed.emit();
  }

  /**
   * Paso 1: regenera el preview desde el store. Limpia cualquier aviso previo y,
   * al éxito, avanza a `PREVIEW` dejando todos los migrables seleccionados.
   *
   * Los ids pueden pasarse explícitamente (útil al operar con contexto dinámico);
   * por defecto se toman de los `input` enlazados por el contenedor.
   */
  requestPreview(courseId = this.courseId(), runId = this.runId()): void {
    if (this.loadingPreview() || this.submitting()) {
      return;
    }
    this.conflictMessage.set(null);
    this.errorMessage.set(null);
    this.loadingPreview.set(true);

    this.store
      .previewActivation(courseId, runId)
      .pipe(finalize(() => { this.loadingPreview.set(false); }))
      .subscribe({
        next: (preview) => {
          this.preview.set(preview);
          this.selectedIds.set([...preview.migrableChallengeIds]);
          this.step.set('PREVIEW');
        },
        error: (error: unknown) => {
          this.preview.set(null);
          this.selectedIds.set([]);
          this.errorMessage.set(messageForError(error));
        }
      });
  }

  /** Avanza al Paso 2 sólo si hay un preview vigente. */
  goToConfirm(): void {
    if (this.preview() === null) {
      return;
    }
    this.conflictMessage.set(null);
    this.errorMessage.set(null);
    this.step.set('CONFIRM');
  }

  /** Vuelve al Paso 1; en 409 el preview quedó consumido, así que se limpia. */
  backToPreview(): void {
    if (this.isConflict()) {
      this.preview.set(null);
      this.selectedIds.set([]);
    }
    this.step.set('PREVIEW');
  }

  /** Actualiza la selección de desafíos migrables. */
  onSelectionChange(ids: readonly string[]): void {
    this.selectedIds.set([...ids]);
  }

  /**
   * Paso 2: confirma la activación. El 409 se detecta como conflicto de preview
   * (token consumido), se avisa y se vuelve al Paso 1; el 404 se traduce al copy
   * de "sin calibración activa" sin banner rojo.
   */
  confirm(courseId = this.courseId(), runId = this.runId()): void {
    const preview = this.preview();
    if (preview === null || this.submitting()) {
      return;
    }
    this.submitting.set(true);
    this.conflictMessage.set(null);
    this.errorMessage.set(null);

    this.store
      .activateCalibration(courseId, runId, {
        previewToken: preview.previewToken,
        challengeIds: [...this.selectedIds()]
      })
      .pipe(finalize(() => { this.submitting.set(false); }))
      .subscribe({
        next: () => {
          this.activated.emit(runId);
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.conflictMessage.set(CONFLICT_MESSAGE);
            this.preview.set(null);
            this.selectedIds.set([]);
            this.step.set('PREVIEW');
            return;
          }
          this.errorMessage.set(messageForError(error));
        }
      });
  }
}

function messageForError(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 409) {
      return CONFLICT_MESSAGE;
    }
    if (error.status === 404) {
      return NO_ACTIVE_CALIBRATION_MESSAGE;
    }
  }
  return NETWORK_MESSAGE;
}
