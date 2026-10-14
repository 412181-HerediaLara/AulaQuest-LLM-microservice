import { ChangeDetectionStrategy, Component, computed, input, model, output } from '@angular/core';

import { GenericEmptyState, GenericRadioGroup, type GenericRadioOption } from '@2026-p4-fe/ui';

/**
 * Estado editorial de un recurso publicado del curso.
 *
 * Sólo `PUBLISHED` puede seleccionarse para una corrida de calibración; `DRAFT`
 * y `SUPERSEDED` se muestran deshabilitados con el motivo visible.
 */
export type ResourceState = 'PUBLISHED' | 'DRAFT' | 'SUPERSEDED';

/** Texto en español de cada estado de versión. */
export const RESOURCE_STATE_LABELS: Readonly<Record<ResourceState, string>> = {
  PUBLISHED: 'Publicada',
  DRAFT: 'Borrador',
  SUPERSEDED: 'Reemplazada'
};

/**
 * Recurso versionado del curso (rúbrica o Golden Set).
 *
 * Es un view-model inmutable que el contenedor resuelve desde el backend. La UI
 * no inventa recursos: si faltan, el selector queda vacío con un estado vacío.
 */
export interface ResourceOption {
  readonly id: string;
  readonly name: string;
  readonly version: number;
  readonly state: ResourceState;
  readonly description?: string;
  readonly caseCount?: number;
  readonly dimensions?: readonly string[];
}

/** Skill adjunta al perfil efectivo de la corrida. */
export interface SkillOption {
  readonly id: string;
  readonly name: string;
  readonly version: number;
  readonly enabledByDefault: boolean;
  readonly isActive: boolean;
  readonly estimatedTokens?: number;
  readonly order?: number;
  readonly description?: string;
}

/** Proyección de un recurso con su disponibilidad de selección. */
export interface SelectableResource {
  readonly resource: ResourceOption;
  readonly selectable: boolean;
  readonly reason: string | null;
  readonly selected: boolean;
}

/**
 * Selector genérico de recursos versionados.
 *
 * Se usa tanto para rúbricas (`minCases = 0`) como para Golden Sets
 * (`minCases = 3`, regla P-4): los no publicados o con menos casos quedan
 * deshabilitados con el motivo explícito. No mantiene estado propio; refleja
 * `selectedId` y emite la selección por `selected`.
 */
@Component({
  selector: 'wb-resource-selector',
  standalone: true,
  imports: [GenericEmptyState, GenericRadioGroup],
  templateUrl: './resource-selector.component.html',
  styleUrl: './resource-selector.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ResourceSelectorComponent {
  /** Recurso que la calibración global ya usa: en una subcalibración se marca como heredado. */
  readonly inheritedId = input<string | null>(null);

  /** Texto del estado; un estado desconocido se muestra tal cual. */
  stateLabel(state: string): string {
    return (RESOURCE_STATE_LABELS as Readonly<Record<string, string>>)[state] ?? state;
  }

  readonly legend = model('Seleccioná un recurso');
  readonly resources = model<readonly ResourceOption[]>([]);
  readonly selectedId = model<string | null>(null);
  readonly minCases = model(0);
  readonly emptyMessage = model('No hay recursos publicados para seleccionar.');

  /** Id del recurso elegido. */
  readonly selected = output<string>();

  /** Recursos con su estado de selección ya resuelto para el template. */
  readonly options = computed<readonly SelectableResource[]>(() =>
    this.resources().map((resource) => {
      const selectable = this.isSelectable(resource);
      return {
        resource,
        selectable,
        reason: selectable ? null : this.disabledReason(resource),
        selected: resource.id === this.selectedId()
      };
    })
  );

  /** Adaptación al control accesible del kit; el selector conserva los detalles en la descripción. */
  readonly radioOptions = computed<GenericRadioOption[]>(() => this.options().map(({ resource, selectable, reason }) => ({
    value: resource.id,
    label: `${resource.name} · v${resource.version} · ${this.stateLabel(resource.state)}`,
    description: [resource.caseCount === undefined ? '' : `${resource.caseCount} ${resource.caseCount === 1 ? 'caso' : 'casos'}`, resource.description ?? '', resource.id === this.inheritedId() ? 'De la calibración global' : '', reason ?? ''].filter(Boolean).join(' · '),
    disabled: !selectable
  })));

  /** Hay al menos un recurso para listar. */
  readonly hasResources = computed(() => this.resources().length > 0);

  /** Un recurso es seleccionable si está publicado y cumple el mínimo de casos. */
  isSelectable(resource: ResourceOption): boolean {
    if (resource.state !== 'PUBLISHED') {
      return false;
    }
    const minCases = this.minCases();
    if (minCases <= 0) {
      return true;
    }
    return (resource.caseCount ?? 0) >= minCases;
  }

  /** Actualiza el modelo y emite el id cuando el control del kit cambia. */
  selectId(id: string | undefined): void {
    if (id === undefined) return;
    const resource = this.resources().find((candidate) => candidate.id === id);
    if (resource !== undefined) this.select(resource);
  }

  /** Emite el id del recurso cuando es seleccionable. */
  select(resource: ResourceOption): void {
    if (!this.isSelectable(resource)) {
      return;
    }
    this.selected.emit(resource.id);
  }

  private disabledReason(resource: ResourceOption): string {
    if (resource.state !== 'PUBLISHED') {
      return `Solo se pueden seleccionar recursos PUBLISHED (estado actual: ${resource.state}).`;
    }
    const minCases = this.minCases();
    const caseCount = resource.caseCount;
    if (caseCount === undefined) {
      return `No se pudo verificar la cantidad de casos; se requieren al menos ${String(minCases)}.`;
    }
    return `Requiere al menos ${String(minCases)} casos (actual: ${String(caseCount)}).`;
  }
}
