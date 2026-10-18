import { GenericButton } from '@2026-p4-fe/ui';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked
} from '@angular/core';
import { catchError, of } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import type { EvaluatorSkillSummary } from '../../skills/models/skill.models';
import { CalibrationApiService } from '../data-access/calibration-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import type { ChallengeDraftSelection, CourseChallenge } from '../models/calibration.models';
import { ChallengeDraftComponent } from '../ui/challenge-draft.component';

/** Mensaje exacto de la precondición D-07. */
export const HIERARCHICAL_PRECONDITION_MESSAGE =
  'Precondición requerida: No es posible subcalibrar desafíos sin una calibración global activa en el curso';

/**
 * Pantalla de subcalibración jerárquica por desafío.
 *
 * Implementa la precondición D-07: si el curso no tiene una calibración global
 * activa (`activeCalibration()` es `null`), la pantalla queda bloqueada. Con una
 * calibración activa, permite seleccionar un desafío y operar su overlay a
 * través del mismo asistente de cuatro pasos que usa la calibración global.
 */
@Component({
  selector: 'wb-hierarchical-calibration',
  standalone: true,
  imports: [GenericButton, ChallengeDraftComponent],
  templateUrl: './hierarchical-calibration.component.html',
  styleUrl: './hierarchical-calibration.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class HierarchicalCalibrationComponent {
  private readonly store = inject(CalibrationStore);
  private readonly skillApi = inject(EvaluatorSkillApiService);
  private readonly calibrationApi = inject(CalibrationApiService);
  readonly context = inject(WorkbenchContextStore);

  readonly title = input('Subcalibración jerárquica por desafío');

  readonly skillCatalog = signal<readonly EvaluatorSkillSummary[]>([]);
  readonly activeCalibration = this.store.activeCalibration;
  readonly challenges = this.store.challenges;
  readonly loading = this.store.loading;
  readonly error = this.store.error;

  /** Rúbrica de la calibración global activa, heredada por cada desafío. */
  readonly baselineRubricId = signal<string | null>(null);
  /** Golden Set con el que se calibró el curso: el que hereda cada subcalibración. */
  readonly baselineGoldenSetId = signal<string | null>(null);
  readonly selectedChallengeId = signal<string | null>(null);

  readonly inheritedSelection = computed<ChallengeDraftSelection>(() => ({
    rubricVersionId: this.baselineRubricId(),
    goldenSetVersionId: this.baselineGoldenSetId(),
    skillKeys: this.skillCatalog()
      .filter((skill) => skill.isActive !== false)
      .map((skill) => skill.skillKey)
  }));

  readonly preconditionMessage = HIERARCHICAL_PRECONDITION_MESSAGE;

  /** Sin calibración global activa la pantalla queda inactiva (D-07). */
  readonly blocked = computed(() => this.activeCalibration() === null);
  readonly hasChallenges = computed(() => this.challenges().length > 0);

  readonly selectedChallenge = computed<CourseChallenge | null>(() => {
    const challengeId = this.selectedChallengeId();
    if (challengeId === null) {
      return null;
    }
    return this.challenges().find((item) => item.id === challengeId) ?? null;
  });

  constructor() {
    // Cuando se conoce la calibración global activa, se trae su rúbrica y su Golden Set: es lo que se hereda.
    effect(() => {
      const active = this.activeCalibration();
      if (active !== null) {
        untracked(() => this.loadBaselineContext(this.context.courseId(), active.calibrationRunId));
      }
    });
    effect(() => {
      this.context.courseId();
      this.context.mode();
      untracked(() => this.initialize());
    });
  }

  readonly challengeSelected = output<CourseChallenge>();
  readonly selectionCleared = output();

  /** Carga la calibración activa y los desafíos de la cohorte (los pide LLM a Desafíos). */
  initialize(): void {
    const courseId = this.context.courseId();
    this.store.loadActiveCalibration(courseId).subscribe({ error: () => undefined });
    this.store.loadCourseChallenges(courseId).subscribe({ error: () => undefined });
    this.skillApi.getCatalog().subscribe({
      next: (items) => {
        this.skillCatalog.set(items);
      },
      error: () => this.skillCatalog.set([])
    });
  }

  /** Trae la rúbrica y el Golden Set de la calibración global activa. */
  private loadBaselineContext(courseId: string, runId: string): void {
    this.calibrationApi
      .getCalibrationRun(courseId, runId)
      .pipe(catchError(() => of(null)))
      .subscribe((run) => {
        if (run === null) {
          return;
        }
        this.baselineRubricId.set(run.rubricVersionId);
        this.baselineGoldenSetId.set(run.goldenSetVersionId);
      });
  }

  /** Selecciona el desafío que el asistente usará como alcance. */
  selectChallenge(challengeId: string): void {
    if (this.blocked()) {
      return;
    }
    const challenge = this.challenges().find((item) => item.id === challengeId);
    if (challenge === undefined) {
      return;
    }
    this.selectedChallengeId.set(challengeId);
    this.challengeSelected.emit(challenge);
  }

  /** Limpia la selección actual. */
  clearSelection(): void {
    this.selectedChallengeId.set(null);
    this.selectionCleared.emit();
  }
}
