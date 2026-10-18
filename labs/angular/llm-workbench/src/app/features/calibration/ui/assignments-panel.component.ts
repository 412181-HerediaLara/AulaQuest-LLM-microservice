import {
  ChangeDetectionStrategy,
  Component,
  OnDestroy,
  computed,
  effect,
  inject,
  signal
} from '@angular/core';
import { Subscription } from 'rxjs';
import { GenericBadge, GenericButtonStyle, GenericCallout, GenericCard, GenericEmptyState, GenericSpinner, GenericTable, GenericTableCell, type GenericTableColumn, type GenericTableRow } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationProblem, ChallengeAssignment } from '../models/calibration.models';

/** Ámbito de la calibración que rige un desafío. */
export type AssignmentScope = 'OVERLAY' | 'INHERITED';

/** Fila de presentación de una asignación de calibración. */
export interface AssignmentRow {
  readonly challengeId: string;
  readonly challengeLabel: string;
  readonly calibrationRunId: string;
  readonly calibrationRunLabel: string;
  readonly scope: AssignmentScope;
  readonly scopeLabel: string;
  readonly active: boolean;
  readonly statusLabel: string;
}

/**
 * Panel de asignaciones de calibración a desafíos.
 *
 * Consume `CalibrationStore.assignments()` (alimentado por
 * `GET /courses/{id}/challenge-calibration-assignments`) y muestra qué
 * calibración rige la evaluación de cada desafío, señalando si es un overlay
 * de subcalibración o si hereda la calibración de curso. Carga sus datos al
 * construirse desde el `courseId` del `WorkbenchContextStore`.
 */
@Component({
  selector: 'wb-assignments-panel',
  standalone: true,
  imports: [GenericBadge, GenericButtonStyle, GenericCallout, GenericCard, GenericEmptyState, GenericSpinner, GenericTable, GenericTableCell],
  templateUrl: './assignments-panel.component.html',
  styleUrl: './assignments-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AssignmentsPanelComponent implements OnDestroy {
  private readonly store = inject(CalibrationStore);
  private readonly context = inject(WorkbenchContextStore);
  private subscriptions = new Subscription();
  private readonly dismissedState = signal(false);

  /** Hay una operación en curso. */
  readonly loading = this.store.loading;
  /** Asignaciones crudas del curso. */
  readonly assignments = this.store.assignments;

  /** Error visible (ocultable por el usuario). */
  readonly error = computed<CalibrationProblem | null>(() =>
    this.dismissedState() ? null : this.store.error()
  );

  /** Filas proyectadas con etiquetas de ámbito y vigencia. */
  readonly rows = computed<readonly AssignmentRow[]>(() =>
    this.store.assignments().map((assignment): AssignmentRow => this.toRow(assignment))
  );
  readonly tableColumns: GenericTableColumn[] = [
    { key: 'challengeLabel', header: 'Desafío' },
    { key: 'calibrationRunLabel', header: 'Calibración' },
    { key: 'scopeLabel', header: 'Ámbito' },
    { key: 'statusLabel', header: 'Estado' }
  ];
  readonly tableRows = computed<GenericTableRow[]>(() => this.rows().map((row) => ({
    challengeLabel: row.challengeLabel,
    calibrationRunLabel: row.calibrationRunLabel,
    scope: row.scope,
    scopeLabel: row.scopeLabel,
    statusLabel: row.statusLabel,
    active: row.active
  })));

  /** El curso tiene asignaciones. */
  readonly hasAssignments = computed(() => this.store.assignments().length > 0);
  /** Desafíos con overlay de subcalibración. */
  readonly overlayCount = computed(
    () => this.store.assignments().filter((assignment) => this.isOverlay(assignment)).length
  );
  /** Desafíos que heredan la calibración de curso. */
  readonly inheritedCount = computed(
    () => this.store.assignments().filter((assignment) => !this.isOverlay(assignment)).length
  );
  /** Asignaciones vigentes (el backend no distingue vigencia; se asumen todas vigentes). */
  readonly activeCount = computed(() => this.store.assignments().length);

  constructor() {
    effect(() => {
      this.context.courseId();
      this.context.mode();
      this.load();
    });
  }

  /** Carga las asignaciones del curso actual (y la calibración activa, para derivar overlay vs. herencia). */
  load(): void {
    this.subscriptions.unsubscribe();
    this.subscriptions = new Subscription();
    this.dismissedState.set(false);
    const courseId = this.context.courseId();
    if (!this.store.activeCalibration()) {
      this.subscriptions.add(this.store.loadActiveCalibration(courseId).subscribe({ error: () => {} }));
    }
    this.subscriptions.add(
      this.store.loadChallengeAssignments(courseId).subscribe({
        error: () => {
          /* El error ya quedó proyectado en `store.error`. */
        }
      })
    );
  }

  /** Recarga las asignaciones. */
  refresh(): void {
    this.load();
  }

  /** Oculta el banner de error actual. */
  dismissError(): void {
    this.dismissedState.set(true);
  }

  /** Abrevia un UUID para mostrarlo sin romper la tabla. */
  shortId(id: string): string {
    return id.length > 8 ? `${id.slice(0, 8)}…` : id;
  }

  /**
   * El backend (`ChallengeAssignmentResponse`) no distingue overlay de
   * herencia explícitamente; se deriva comparando contra la calibración
   * activa del curso: si el `calibrationRunId` de la asignación coincide con
   * la calibración activa, el desafío hereda la calibración de curso: si
   * difiere, es una subcalibración propia (overlay) de ese desafío.
   */
  private isOverlay(assignment: ChallengeAssignment): boolean {
    const activeRunId = this.store.activeCalibration()?.calibrationRunId;
    return activeRunId !== undefined && assignment.calibrationRunId !== activeRunId;
  }

  private toRow(assignment: ChallengeAssignment): AssignmentRow {
    const overlay = this.isOverlay(assignment);
    return {
      challengeId: assignment.challengeId,
      challengeLabel: assignment.challengeName ?? this.shortId(assignment.challengeId),
      calibrationRunId: assignment.calibrationRunId,
      calibrationRunLabel: this.shortId(assignment.calibrationRunId),
      scope: overlay ? 'OVERLAY' : 'INHERITED',
      scopeLabel: overlay ? 'Subcalibración del desafío' : 'Calibración de curso',
      // El backend no envía vigencia por asignación; toda fila devuelta se asume vigente.
      active: true,
      statusLabel: 'Vigente'
    };
  }

  ngOnDestroy(): void {
    this.subscriptions.unsubscribe();
  }
}
