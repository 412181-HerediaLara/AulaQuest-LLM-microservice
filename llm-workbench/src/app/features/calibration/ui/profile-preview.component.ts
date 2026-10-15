import { ChangeDetectionStrategy, Component, computed, input, model } from '@angular/core';
import { GenericBadge, GenericCard, GenericEmptyState } from '@2026-p4-fe/ui';

import { dimensionLabel } from './metrics-table.component';

/** Orden canónico de las dimensiones en la tabla; las demás van al final. */
const DIMENSION_COLUMN_ORDER: readonly string[] = ['AUTONOMY', 'CLARITY', 'PROGRESSION', 'COMPLIANCE', 'EFFICIENCY'];
import type { ResourceOption, SkillOption } from './resource-selector.component';

/** Caso de prueba del Golden Set tal como lo proyecta el perfil. */
export interface ProfileCase {
  readonly id: string;
  readonly label: string;
  readonly selected: boolean;
  /** Puntaje de referencia del docente por dimensión, si ya se cargó el detalle del caso. */
  readonly scores?: Readonly<Record<string, number>>;
  /** Huella de la conversación, para detectar casos repetidos sin mostrar su contenido. */
  readonly transcriptKey?: string;
}

/**
 * Observaciones objetivas sobre los casos elegidos que suelen explicar un desvío
 * del modelo: puntajes idénticos en todas las dimensiones y casos repetidos.
 */
export function goldenSetNotes(cases: readonly ProfileCase[]): readonly string[] {
  const notes: string[] = [];
  const uniform = cases.filter((item) => {
    const values = Object.values(item.scores ?? {});
    return values.length > 1 && values.every((value) => value === values[0]);
  });
  if (uniform.length > 0) {
    notes.push(
      `${uniform.length} de ${cases.length} casos tienen el mismo puntaje en todas las dimensiones. ` +
        'El modelo puntúa cada dimensión por separado: si el criterio docente fue uno solo para todo el caso, ' +
        'es esperable que el modelo difiera en alguna.'
    );
  }
  const seen = new Map<string, number>();
  for (const item of cases) {
    if (item.transcriptKey !== undefined) {
      seen.set(item.transcriptKey, (seen.get(item.transcriptKey) ?? 0) + 1);
    }
  }
  const repeated = [...seen.values()].filter((count) => count > 1).length;
  if (repeated > 0) {
    notes.push(
      `Hay ${repeated} conversación(es) repetida(s) en el Golden Set: un mismo desacuerdo cuenta varias veces.`
    );
  }
  return notes;
}

/**
 * Previsualización del perfil efectivo que el servidor enviará al modelo.
 * TODO(ui-kit): GenericTable no permite conservar encabezados de fila con scope="row" en esta matriz dinámica.
 *
 * Compone la rúbrica base (con sus dimensiones), los casos seleccionados del
 * Golden Set y la lista ordenada de skills adjuntas. Es puramente presentacional:
 * no muta selecciones ni habla con la red.
 */
@Component({
  selector: 'wb-profile-preview',
  standalone: true,
  imports: [GenericBadge, GenericCard, GenericEmptyState],
  templateUrl: './profile-preview.component.html',
  styleUrl: './profile-preview.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ProfilePreviewComponent {
  readonly rubric = model<ResourceOption | null>(null);
  readonly goldenSet = model<ResourceOption | null>(null);
  readonly cases = model<readonly ProfileCase[]>([]);
  readonly skills = model<readonly SkillOption[]>([]);
  /** Rúbrica y Golden Set de la calibración global: en una subcalibración se indica si se heredan o reemplazan. */
  readonly inheritedRubricId = input<string | null>(null);
  readonly inheritedGoldenSetId = input<string | null>(null);

  /** `null` fuera de una subcalibración; si no, si la rúbrica elegida es la heredada. */
  readonly rubricStatus = computed<'Heredada' | 'Reemplazada' | null>(() => {
    const inherited = this.inheritedRubricId();
    const chosen = this.rubric()?.id;
    return inherited === null || chosen === undefined ? null : chosen === inherited ? 'Heredada' : 'Reemplazada';
  });
  readonly goldenSetStatus = computed<'Heredado' | 'Reemplazado' | null>(() => {
    const inherited = this.inheritedGoldenSetId();
    const chosen = this.goldenSet()?.id;
    return inherited === null || chosen === undefined ? null : chosen === inherited ? 'Heredado' : 'Reemplazado';
  });

  /** Hay rúbrica y Golden Set elegidos. */
  readonly hasProfile = computed(() => this.rubric() !== null && this.goldenSet() !== null);

  /** Dimensiones evaluadas por la rúbrica base. */
  readonly dimensions = computed<readonly string[]>(() => this.rubric()?.dimensions ?? []);

  /** Casos del Golden Set efectivamente incluidos en el perfil. */
  readonly selectedCases = computed(() => this.cases().filter((item) => item.selected));

  /** Skills ordenadas por prioridad de aplicación; sin orden explícito van al final. */
  readonly orderedSkills = computed<readonly SkillOption[]>(() =>
    this.skills()
      .map((skill) => ({ skill, order: skill.order ?? Number.MAX_SAFE_INTEGER }))
      .sort((left, right) => left.order - right.order)
      .map((entry) => entry.skill)
  );

  /** Avisos objetivos sobre los casos elegidos. */
  readonly notes = computed(() => goldenSetNotes(this.selectedCases()));

  /** Columnas de la tabla de puntajes: las dimensiones presentes en los casos elegidos, en orden canónico. */
  readonly scoreColumns = computed<readonly { readonly key: string; readonly label: string }[]>(() => {
    const present = new Set(this.selectedCases().flatMap((item) => Object.keys(item.scores ?? {})));
    const ordered = [
      ...DIMENSION_COLUMN_ORDER.filter((key) => present.has(key)),
      ...[...present].filter((key) => !DIMENSION_COLUMN_ORDER.includes(key))
    ];
    return ordered.map((key) => ({ key, label: dimensionLabel(key) }));
  });

  /** Hay puntajes del docente para mostrar (el detalle de los casos ya se cargó). */
  readonly hasScores = computed(() => this.scoreColumns().length > 0);

  /** Puntaje del docente de un caso en una dimensión, o un guion si no lo hay. */
  scoreOf(testCase: ProfileCase, key: string): string {
    const value = testCase.scores?.[key];
    return value === undefined ? '—' : String(value);
  }

  readonly skillCount = computed(() => this.orderedSkills().length);
  readonly caseCount = computed(() => this.selectedCases().length);
}
