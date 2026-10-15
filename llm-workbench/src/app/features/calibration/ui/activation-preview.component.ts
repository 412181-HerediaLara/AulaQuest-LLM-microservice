import { ChangeDetectionStrategy, Component, computed, model, output } from '@angular/core';
import { GenericBadge, GenericButtonStyle, GenericCheckbox, GenericEmptyState } from '@2026-p4-fe/ui';

import type { ActivationPreview } from '../models/calibration.models';

/** Etiqueta humana usada como tooltip de los desafíos bloqueados. */
export const LOCKED_CHALLENGE_TOOLTIP = 'Bloqueado por evaluación en progreso';

/**
 * Desglose presentacional de un preview de activación.
 *
 * No tiene estado propio ni habla con servicios: recibe el `ActivationPreview`
 * ya resuelto y los ids seleccionados, y emite los cambios de selección al
 * contenedor (`activation-dialog`). Los desafíos bloqueados nunca son
 * seleccionables: el backend los excluye de la migración (`locked_at`).
 */
@Component({
  selector: 'wb-activation-preview',
  standalone: true,
  imports: [GenericBadge, GenericButtonStyle, GenericCheckbox, GenericEmptyState],
  templateUrl: './activation-preview.component.html',
  styleUrl: './activation-preview.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ActivationPreviewComponent {
  readonly preview = model<ActivationPreview | null>(null);
  readonly selectedIds = model<readonly string[]>([]);
  readonly lockedTooltip = model(LOCKED_CHALLENGE_TOOLTIP);
  /** Cuando el 409 consumió el token, se atenúa el desglose. */
  readonly stale = model(false);

  /**
   * Nueva selección de desafíos migrables (ids incluidos).
   *
   * Además de emitir, el componente actualiza su `selectedIds` local para
   * soportar el uso como presentacional puro y el enlace bidireccional.
   */
  readonly selectionChange = output<readonly string[]>();

  readonly migrableIds = computed(() => this.preview()?.migrableChallengeIds ?? []);
  readonly lockedIds = computed(() => this.preview()?.lockedChallengeIds ?? []);
  readonly hasMigrable = computed(() => this.migrableIds().length > 0);
  readonly hasLocked = computed(() => this.lockedIds().length > 0);
  readonly allSelected = computed(() => {
    const migrable = this.migrableIds();
    return migrable.length > 0 && migrable.every((id) => this.isSelected(id));
  });

  isSelected(challengeId: string): boolean {
    return this.selectedIds().includes(challengeId);
  }

  toggle(challengeId: string): void {
    if (this.stale() || !this.migrableIds().includes(challengeId)) {
      return;
    }
    const current = this.selectedIds();
    const next = current.includes(challengeId)
      ? current.filter((id) => id !== challengeId)
      : [...current, challengeId];
    this.applySelection(next);
  }

  toggleAll(): void {
    if (this.stale()) {
      return;
    }
    this.applySelection(this.allSelected() ? [] : [...this.migrableIds()]);
  }

  private applySelection(next: readonly string[]): void {
    this.selectedIds.set([...next]);
    this.selectionChange.emit(next);
  }
}
