import { ChangeDetectionStrategy, Component, computed, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ArcadeTone, GenericBadge, GenericButton, GenericCard, GenericStat } from '@2026-p4-fe/ui';
import { DraftCounts, DraftStatus } from '../../models/generator.models';

/**
 * Componente standalone para la barra de versiones y acciones de aprobación global del borrador.
 * Controla el versionado del borrador generado, KPIs por estado y cierre inmutable del conjunto.
 */
@Component({
  selector: 'app-draft-version-bar',
  standalone: true,
  imports: [FormsModule, GenericCard, GenericBadge, GenericButton, GenericStat],
  templateUrl: './draft-version-bar.component.html',
  styleUrl: './draft-version-bar.component.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftVersionBarComponent {
  /** Versión actual cargada del borrador (v1, v2, ...). */
  readonly version = input.required<number>();

  /** Estado general del borrador ('IN_REVIEW' o 'APPROVED'). */
  readonly draftStatus = input.required<DraftStatus>();

  /** Conteo consolidado de preguntas por estado de revisión. */
  readonly counts = input.required<DraftCounts>();

  /** Identificador o nombre del docente que aprobó el conjunto, o null. */
  readonly approvedBy = input<string | null>(null);

  /** Fecha y hora de aprobación formal en formato ISO, o null. */
  readonly approvedAt = input<string | null>(null);

  /** True si una operación masiva o de versión está en ejecución. */
  readonly busy = input<boolean>(false);

  /** Emite al solicitar cargar una versión específica del borrador. */
  readonly loadVersion = output<number>();

  /** Emite para aprobar masivamente todas las preguntas que continúan en PENDING. */
  readonly approveAllPending = output<void>();

  /** Emite para aprobar formalmente el conjunto de preguntas (cierre de versión). */
  readonly approveSet = output<{ acknowledgeRetiredSources: boolean }>();

  /** Emite para abrir una nueva versión editable a partir de un borrador ya aprobado. */
  readonly newVersion = output<void>();

  // Estado local para selector y checkbox
  readonly selectedVersionInput = signal<number>(1);
  readonly acknowledgeRetired = signal<boolean>(false);

  readonly isApproved = computed(() => this.draftStatus() === 'APPROVED');

  readonly statusTone = computed<ArcadeTone>(() =>
    this.isApproved() ? 'green' : 'gold',
  );

  readonly statusLabel = computed(() =>
    this.isApproved() ? 'CONJUNTO APROBADO' : 'EN REVISIÓN',
  );

  readonly totalCount = computed(() => {
    const c = this.counts();
    return (c?.pending ?? 0) + (c?.approved ?? 0) + (c?.discarded ?? 0);
  });

  onLoadClick(): void {
    const v = Number(this.selectedVersionInput());
    if (v >= 1) {
      this.loadVersion.emit(v);
    }
  }

  onApproveSetClick(): void {
    this.approveSet.emit({
      acknowledgeRetiredSources: this.acknowledgeRetired(),
    });
  }
}
