import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  model,
  output,
  signal,
  untracked
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { GenericButton, GenericCallout, GenericCard, GenericCheckbox, GenericEmptyState, GenericStepper } from '@2026-p4-fe/ui';
import { catchError, forkJoin, of, switchMap } from 'rxjs';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { humanMessageFor } from '../../../core/http/problem-detail.model';
import { generateUuidV4 } from '../../../core/util/uuid';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import type { CourseGoldenSetView } from '../../golden-sets/models/golden-set.models';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { RubricPackApiService } from '../../rubric-packs/data-access/rubric-pack-api.service';
import { EvaluatorSkillApiService } from '../../skills/data-access/skill-api.service';
import type { ContextBudgetEstimate } from '../../skills/models/skill.models';
import { ShadowModelsApiService } from '../../shadow-models/data-access/shadow-models-api.service';
import { CalibrationStore } from '../data-access/calibration-store';
import { SubcalibrationStore } from '../data-access/subcalibration-store';
import type { ChallengeDraftSelection, StartCalibrationRequest } from '../models/calibration.models';
import { dimensionLabel } from '../ui/metrics-table.component';
import { ProfilePreviewComponent, type ProfileCase } from '../ui/profile-preview.component';
import { ResourceSelectorComponent, type ResourceOption, type SkillOption } from '../ui/resource-selector.component';
import { TokenEstimateComponent } from '../ui/token-estimate.component';

/** Paso del wizard de calibración global. */
export interface CalibrationWizardStep {
  readonly index: number;
  readonly label: string;
}

/** Pasos del wizard, en orden (D-144). */
export const CALIBRATION_WIZARD_STEPS: readonly CalibrationWizardStep[] = [
  { index: 1, label: 'Rúbrica' },
  { index: 2, label: 'Golden Set' },
  { index: 3, label: 'Skills' },
  { index: 4, label: 'Revisión' }
];

/**
 * Wizard de calibración global de curso (D-144).
 *
 * Smart component que orquesta la selección de rúbrica publicada, Golden Set
 * publicado y skills adjuntas, previsualiza el perfil efectivo y estima el
 * presupuesto de contexto (D-153) antes de despachar `POST /calibrations` con
 * una `Idempotency-Key` estable por formulario. El modelo candidato lo elige el
 * servidor: la UI no ofrece selector de modelo.
 *
 * El catálogo de recursos llega por binding (el contenedor lo resuelve desde el
 * backend); el wizard no habla con la red salvo por `CalibrationStore`.
 */
@Component({
  selector: 'wb-calibration-wizard',
  standalone: true,
  imports: [
    ResourceSelectorComponent,
    ProfilePreviewComponent,
    TokenEstimateComponent,
    GenericButton,
    GenericCallout,
    GenericCard,
    GenericCheckbox,
    GenericEmptyState,
    GenericStepper,
    RouterLink
  ],
  templateUrl: './calibration-wizard.component.html',
  styleUrl: './calibration-wizard.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationWizardComponent {
  private readonly store = inject(CalibrationStore);
  private readonly router = inject(Router);
  private readonly skillApi = inject(EvaluatorSkillApiService);
  private readonly shadowModelsApi = inject(ShadowModelsApiService);
  private readonly rubricApi = inject(RubricApiService);
  private readonly rubricPackApi = inject(RubricPackApiService);
  private readonly goldenSetApi = inject(GoldenSetApiService);
  private readonly context = inject(WorkbenchContextStore);
  private readonly subcalibrationStore = inject(SubcalibrationStore);
  private readonly liveGoldenSets = signal<readonly CourseGoldenSetView[]>([]);
  readonly contextEstimate = signal<ContextBudgetEstimate | null>(null);
  readonly estimateLoading = signal(false);
  readonly estimateError = signal<string | null>(null);
  readonly catalogLoading = signal(false);
  readonly targetLoading = signal(false);
  private readonly calibrationModel = signal<string | null>(null);
  private estimateSequence = 0;

  readonly courseId = model('');
  /** Golden Set a preseleccionar (llega por `?goldenSet=`), p. ej. la versión corregida tras revisar una calibración. */
  readonly goldenSet = input<string | undefined>(undefined);
  /** Rúbrica a preseleccionar (llega por `?rubric=`). */
  readonly rubric = input<string | undefined>(undefined);
  /** Al recibir un desafío, el mismo asistente guarda un borrador de subcalibración. */
  readonly challengeId = input<string | null>(null);
  readonly challengeTitle = input<string>('');
  /** Perfil global que se hereda hasta que exista un borrador propio del desafío. */
  readonly inheritedSelection = input<ChallengeDraftSelection | null>(null);
  readonly rubrics = model<readonly ResourceOption[]>([]);
  readonly goldenSets = model<readonly ResourceOption[]>([]);
  readonly goldenSetCases = model<readonly ProfileCase[]>([]);
  readonly skills = model<readonly SkillOption[]>([]);
  readonly warningLimitTokens = model(8000);

  /** Emite el id de la corrida recién creada (202 Accepted). */
  readonly started = output<string>();

  readonly steps = CALIBRATION_WIZARD_STEPS.map((step) => ({ id: String(step.index), label: step.label, locked: false }));
  readonly stepItems = computed(() => this.steps.map((item, index) => ({ ...item, locked: !this.canGoTo(index + 1) })));
  readonly step = signal(1);
  readonly selectedRubricId = signal<string | null>(null);
  readonly selectedGoldenSetId = signal<string | null>(null);
  readonly selectedSkillIds = signal<readonly string[]>([]);
  readonly subcalibrationLoading = this.subcalibrationStore.loading;
  readonly subcalibrationSaving = this.subcalibrationStore.saving;
  readonly subcalibrationError = this.subcalibrationStore.error;
  readonly subcalibrationSavedAt = this.subcalibrationStore.savedAt;
  // `withComponentInputBinding` puede dejar el input en `undefined` cuando la ruta no trae el parámetro.
  readonly isChallengeWizard = computed(() => this.challengeId() != null);
  readonly effectiveInheritedSelection = computed(
    () => this.subcalibrationStore.selection() ?? this.inheritedSelection()
  );
  readonly rubricInheritanceLabel = computed(() =>
    this.selectedRubricId() === this.inheritedSelection()?.rubricVersionId
      ? 'Heredada de la calibración global'
      : 'Reemplazada para este desafío'
  );
  readonly goldenSetInheritanceLabel = computed(() =>
    this.selectedGoldenSetId() === this.inheritedSelection()?.goldenSetVersionId
      ? 'Heredado de la calibración global'
      : 'Reemplazado para este desafío'
  );
  readonly skillsInheritanceLabel = computed(() => {
    const inherited = this.inheritedSelection()?.skillKeys ?? [];
    const selected = this.selectedSkillIds();
    return inherited.length === selected.length && inherited.every((key, index) => selected[index] === key)
      ? 'Heredadas de la calibración global'
      : 'Reemplazadas para este desafío';
  });

  private idempotencyKey = generateUuidV4();
  private idempotencyPayloadSignature = '';

  constructor() {
    // El catálogo y el modelo objetivo salen de la API en LIVE y de sus fixtures en MOCK.
    effect(() => {
      const courseId = this.courseId();
      if (courseId.length === 0) {
        return;
      }
      untracked(() => this.loadLiveCatalog(courseId));
    });
    effect(() => {
      const courseId = this.courseId();
      if (courseId.length === 0) return;
      untracked(() => this.loadCalibrationTarget(courseId));
    });
    effect(() => {
      const courseId = this.courseId();
      const goldenSetId = this.selectedGoldenSetId();
      const skillIds = this.selectedSkillIds();
      const modelId = this.calibrationModel();
      if (!courseId || !goldenSetId || !modelId) {
        this.estimateSequence += 1;
        this.contextEstimate.set(null);
        return;
      }
      untracked(() => void this.estimateSelectedContext(courseId, goldenSetId, skillIds, modelId));
    });
    effect(() => {
      const challengeId = this.challengeId();
      if (challengeId == null || this.courseId().length === 0) {
        return;
      }
      untracked(() => {
        void this.subcalibrationStore.load(this.courseId(), challengeId);
      });
    });
    effect(() => {
      const inherited = this.effectiveInheritedSelection();
      const rubrics = this.rubrics();
      const sets = this.goldenSets();
      if (!this.isChallengeWizard() || inherited == null || rubrics.length === 0 || sets.length === 0) {
        return;
      }
      untracked(() => this.applyChallengeSelection(inherited, rubrics, sets));
    });
    effect(() => {
      const view = this.liveGoldenSets().find((set) => set.id === this.selectedGoldenSetId());
      if (view !== undefined) {
        untracked(() => {
          this.goldenSetCases.set(
            view.cases.map((item, index) => ({ id: item.id, label: `Caso ${index + 1}`, selected: true }))
          );
          this.loadGoldenSetDetail(this.courseId(), view.id);
        });
      }
    });
  }

  /** Completa los casos con los puntajes de referencia del docente, para que se vean antes de calibrar. */
  private loadGoldenSetDetail(courseId: string, versionId: string): void {
    this.goldenSetApi
      .getGoldenSetDetail(courseId, versionId)
      .pipe(catchError(() => of(null)))
      .subscribe((detail) => {
        if (detail === null || this.selectedGoldenSetId() !== versionId) {
          return;
        }
        this.goldenSetCases.set(
          detail.cases.map((item, index) => ({
            id: item.id,
            label: `Caso ${index + 1}`,
            selected: true,
            scores: item.referenceScores,
            transcriptKey: item.transcript.map((message) => `${message.role}:${message.content}`).join('\n')
          }))
        );
      });
  }

  /** Completa cada rúbrica con sus dimensiones y pesos, para elegir sabiendo qué evalúa cada una. */
  private loadRubricWeights(
    courseId: string, rubricIds: readonly string[], packIds: readonly string[]
  ): void {
    if (rubricIds.length + packIds.length === 0) {
      return;
    }
    forkJoin(
      [
        ...rubricIds.map((id) => this.rubricApi.getRubricDetail(courseId, id)),
        ...packIds.map((id) => this.rubricPackApi.get(courseId, id))
      ].map((request) => request.pipe(catchError(() => of(null))))
    ).subscribe((details) => {
      if (this.courseId() !== courseId) {
        return;
      }
      const byId = new Map(details.flatMap((detail) => (detail === null ? [] : [[detail.id, detail] as const])));
      this.rubrics.update((current) =>
        current.map((option) => {
          const detail = byId.get(option.id);
          if (detail === undefined || detail.dimensions.length === 0) {
            return option;
          }
          const dimensions = detail.dimensions.map(
            (item) => `${dimensionLabel(item.key)} ${item.weight} %`
          );
          return { ...option, dimensions, description: dimensions.join(' · ') };
        })
      );
    });
  }

  /** Si se llegó con una rúbrica y un Golden Set ya elegidos, los deja marcados y salta a la revisión. */
  private applyPreselection(
    rubrics: readonly { readonly id: string }[],
    sets: readonly { readonly id: string }[]
  ): void {
    const wantedRubric = this.rubric();
    const wantedSet = this.goldenSet();
    const rubricFound = wantedRubric !== undefined && rubrics.some((item) => item.id === wantedRubric);
    const setFound = wantedSet !== undefined && sets.some((item) => item.id === wantedSet);
    if (rubricFound) {
      this.selectedRubricId.set(wantedRubric);
    }
    if (setFound) {
      this.selectedGoldenSetId.set(wantedSet);
    }
    if (rubricFound && setFound) {
      this.step.set(4);
    }
  }

  /** Precarga el mismo perfil del curso o el último borrador del desafío. */
  private applyChallengeSelection(
    selection: ChallengeDraftSelection,
    rubrics: readonly { readonly id: string }[],
    sets: readonly { readonly id: string }[]
  ): void {
    if (selection.rubricVersionId !== null && rubrics.some((item) => item.id === selection.rubricVersionId)) {
      this.selectedRubricId.set(selection.rubricVersionId);
    }
    if (selection.goldenSetVersionId !== null && sets.some((item) => item.id === selection.goldenSetVersionId)) {
      this.selectedGoldenSetId.set(selection.goldenSetVersionId);
    }
    this.selectedSkillIds.set(
      selection.skillKeys.filter((id) => this.skills().some((skill) => skill.id === id))
    );
  }

  /** Carga rúbricas, Golden Sets y skills reales del curso y descarta lo elegido que ya no exista. */
  private loadLiveCatalog(courseId: string): void {
    this.catalogError.set(null);
    this.catalogLoading.set(true);
    this.rubrics.set([]);
    this.goldenSets.set([]);
    this.skills.set([]);
    forkJoin({
      rubrics: this.rubricApi.listRubrics(courseId),
      packs: this.rubricPackApi.list(courseId),
      sets: this.goldenSetApi.listGoldenSets(courseId),
      skills: this.skillApi.getCatalog()
    }).subscribe({
      next: ({ rubrics, packs, sets, skills }) => {
      this.catalogLoading.set(false);
      if (this.courseId() !== courseId) {
        return;
      }
      this.rubrics.set(
        [...rubrics, ...packs].map((rubric) => ({
          id: rubric.id,
          name: rubric.name,
          version: rubric.version,
          state: rubric.state as ResourceOption['state']
        }))
      );
      this.liveGoldenSets.set(sets);
      this.goldenSets.set(
        sets.map((set) => ({
          id: set.id,
          name: set.name,
          version: set.version,
          state: set.state as ResourceOption['state'],
          caseCount: set.cases.length
        }))
      );
      this.skills.set(
        skills.map((skill, index) => ({
          id: skill.skillKey,
          name: skill.name,
          version: 1,
          enabledByDefault: false,
          isActive: skill.isActive ?? true,
          order: index + 1,
          description: skill.description
        }))
      );
      const selectableRubrics = [...rubrics, ...packs];
      if (!selectableRubrics.some((rubric) => rubric.id === this.selectedRubricId())) {
        this.selectedRubricId.set(null);
      }
      if (!sets.some((set) => set.id === this.selectedGoldenSetId())) {
        this.selectedGoldenSetId.set(null);
      }
      this.selectedSkillIds.set([]);
      this.applyPreselection(selectableRubrics, sets);
      this.loadRubricWeights(courseId, rubrics.map((rubric) => rubric.id), packs.map((pack) => pack.id));
      },
      error: () => {
        this.catalogLoading.set(false);
        if (this.courseId() === courseId) {
          this.catalogError.set('No se pudieron cargar los recursos del curso. Reintentá antes de continuar.');
        }
      }
    });
  }

  private loadCalibrationTarget(courseId: string): void {
    this.estimateError.set(null);
    this.targetLoading.set(true);
    this.shadowModelsApi.getCalibrationTarget().subscribe({
      next: (target) => {
        if (this.courseId() !== courseId) return;
        this.targetLoading.set(false);
        this.calibrationModel.set(target?.modelId ?? null);
        if (target === null) this.estimateError.set('No hay un modelo objetivo de calibración configurado.');
      },
      error: () => {
        if (this.courseId() === courseId) {
          this.targetLoading.set(false);
          this.calibrationModel.set(null);
          this.estimateError.set('No se pudo cargar el modelo objetivo. Reintentá antes de continuar.');
        }
      }
    });
  }

  private async estimateSelectedContext(
    courseId: string,
    goldenSetId: string,
    skillIds: readonly string[],
    modelId: string
  ): Promise<void> {
    const sequence = ++this.estimateSequence;
    this.estimateLoading.set(true);
    this.estimateError.set(null);
    this.contextEstimate.set(null);
    try {
      const [goldenSet, skillContents] = await Promise.all([
        firstValueFrom(this.goldenSetApi.getGoldenSetDetail(courseId, goldenSetId)),
        Promise.all(skillIds.map(async (skillKey) => {
          const versions = await firstValueFrom(this.skillApi.getSkillVersions(skillKey));
          const latest = [...versions]
            .filter((version) => version.state === 'AVAILABLE')
            .sort((left, right) => right.version - left.version)[0];
          if (latest === undefined) throw new Error('No se encontró una versión disponible de una skill.');
          const content = await firstValueFrom(this.skillApi.getSkillVersionContent(latest.skillVersionId));
          if (content.contentMarkdown == null) throw new Error('La versión de skill no incluye su contenido.');
          return [skillKey, content.contentMarkdown] as const;
        }))
      ]);
      if (this.courseId() !== courseId || this.selectedGoldenSetId() !== goldenSetId || sequence !== this.estimateSequence) return;
      const components: Record<string, string> = {
        golden_set_cases: goldenSet.cases.map((item) => item.transcript.map((message) => `${message.role}: ${message.content}`).join('\n')).join('\n\n')
      };
      for (const [skillKey, content] of skillContents) components[`skill_${skillKey}`] = content;
      const estimate = await firstValueFrom(this.skillApi.estimateContext(modelId, components));
      if (sequence === this.estimateSequence) this.contextEstimate.set(estimate);
    } catch {
      if (sequence === this.estimateSequence) {
        this.estimateError.set('No se pudo estimar el contexto real. Reintentá antes de iniciar la calibración.');
      }
    } finally {
      if (sequence === this.estimateSequence) this.estimateLoading.set(false);
    }
  }

  retryContextEstimate(): void {
    const courseId = this.courseId();
    const goldenSetId = this.selectedGoldenSetId();
    const modelId = this.calibrationModel();
    if (courseId && goldenSetId && modelId) {
      void this.estimateSelectedContext(courseId, goldenSetId, this.selectedSkillIds(), modelId);
    } else if (courseId && !modelId) {
      this.loadCalibrationTarget(courseId);
    }
  }

  readonly loading = this.store.loading;
  readonly problem = this.store.error;
  readonly catalogError = signal<string | null>(null);
  readonly problemMessage = computed(() => humanMessageFor(this.problem()));

  /** Rúbrica publicada elegida. */
  readonly selectedRubric = computed(
    () => this.rubrics().find((resource) => resource.id === this.selectedRubricId()) ?? null
  );

  /** Golden Set publicado elegido. */
  readonly selectedGoldenSet = computed(
    () => this.goldenSets().find((resource) => resource.id === this.selectedGoldenSetId()) ?? null
  );

  /** Skills adjuntas, en el orden de aplicación elegido. */
  readonly orderedSkills = computed<readonly SkillOption[]>(() => {
    const available = this.skills();
    return this.selectedSkillIds()
      .map((id) => available.find((skill) => skill.id === id))
      .filter((skill): skill is SkillOption => skill !== undefined);
  });

  /** Tokens estimados por cada skill adjunta. */
  readonly skillTokens = computed<readonly number[]>(() => {
    const components = this.contextEstimate()?.components ?? {};
    return this.orderedSkills().map((skill) => components[`skill_${skill.id}`] ?? 0);
  });

  /** Tokens del Golden Set seleccionado (`casos × tokens por caso`). */
  readonly testCaseTokens = computed(
    () => this.contextEstimate()?.components['golden_set_cases'] ?? 0
  );

  readonly hardLimitTokens = computed(() => this.contextEstimate()?.limitTokens ?? 0);

  readonly skillsTotalTokens = computed(() =>
    this.skillTokens().reduce((total, value) => total + value, 0)
  );

  readonly totalTokens = computed(
    () => this.contextEstimate()?.estimatedTokens ?? 0
  );

  /** La estimación entra en el límite máximo de contexto. */
  readonly withinLimit = computed(() => this.contextEstimate()?.withinLimit === true);

  readonly isFirstStep = computed(() => this.step() === 1);
  readonly isLastStep = computed(() => this.step() === this.steps.length);
  readonly canAdvance = computed(
    () => !this.isLastStep() && this.isStepComplete(this.step())
  );

  /** Habilita "Iniciar Calibración": rúbrica, Golden Set válidos y contexto dentro del límite. */
  readonly canStart = computed(
    () =>
      this.selectedRubric() !== null &&
      this.selectedGoldenSet() !== null &&
      this.catalogError() === null &&
      !this.catalogLoading() &&
      !this.targetLoading() &&
      !this.estimateLoading() &&
      this.estimateError() === null &&
      this.contextEstimate() !== null &&
      this.withinLimit() &&
      !this.loading()
  );

  readonly canSaveChallenge = computed(
    () => this.isChallengeWizard() && this.canStart() && !this.subcalibrationSaving()
  );

  /** Un paso está completo según su precondición. */
  isStepComplete(step: number): boolean {
    switch (step) {
      case 1:
        return this.selectedRubric() !== null;
      case 2:
        return this.selectedGoldenSet() !== null;
      case 3:
        return true;
      case 4:
        return this.withinLimit();
      default:
        return false;
    }
  }

  /** Permite retroceder libremente y avanzar sólo si los pasos previos están completos. */
  canGoTo(step: number): boolean {
    if (step < 1 || step > this.steps.length) {
      return false;
    }
    if (step <= this.step()) {
      return true;
    }
    for (let current = this.step(); current < step; current += 1) {
      if (!this.isStepComplete(current)) {
        return false;
      }
    }
    return true;
  }

  selectRubric(id: string): void {
    this.selectedRubricId.set(id);
  }

  selectGoldenSet(id: string): void {
    this.selectedGoldenSetId.set(id);
  }

  isSkillSelected(id: string): boolean {
    return this.selectedSkillIds().includes(id);
  }

  toggleSkill(id: string): void {
    const current = this.selectedSkillIds();
    if (current.includes(id)) {
      this.selectedSkillIds.set(current.filter((item) => item !== id));
      return;
    }
    this.selectedSkillIds.set([...current, id]);
  }

  /** Mueve una skill una posición arriba (`-1`) o abajo (`+1`) en el orden. */
  moveSkill(id: string, delta: -1 | 1): void {
    const current = [...this.selectedSkillIds()];
    const index = current.indexOf(id);
    if (index < 0) {
      return;
    }
    const target = index + delta;
    if (target < 0 || target >= current.length) {
      return;
    }
    const reordered = current.filter((_item, position) => position !== index);
    reordered.splice(target, 0, id);
    this.selectedSkillIds.set(reordered);
  }

  next(): void {
    if (this.canAdvance()) {
      this.step.set(this.step() + 1);
    }
  }

  back(): void {
    if (!this.isFirstStep()) {
      this.step.set(this.step() - 1);
    }
  }

  goTo(step: number): void {
    if (this.canGoTo(step)) {
      this.step.set(step);
    }
  }

  /** Despacha la corrida; en 202 emite el runId y navega al monitor. */
  start(): void {
    const courseId = this.courseId();
    const rubric = this.selectedRubric();
    const goldenSet = this.selectedGoldenSet();
    if (!this.canStart() || courseId.length === 0 || rubric === null || goldenSet === null) {
      return;
    }

    const body: StartCalibrationRequest = {
      rubricVersionId: rubric.id,
      goldenSetVersionId: goldenSet.id
    };

    /**
     * `POST /calibrations` no acepta skills en su payload
     * (`CalibrationRunController.Request` solo tiene rubric/golden set): el
     * motor de ejecución lee las skills activas del curso en el momento de
     * correr. Por eso hay que fijarlas primero con la activación por curso
     * ya existente (`PUT /courses/{courseId}/evaluator-skills`) y recién
     * después despachar la corrida.
     */
    const skillIds = this.selectedSkillIds();
    const payloadSignature = JSON.stringify({ courseId, body, skillIds });
    if (payloadSignature !== this.idempotencyPayloadSignature) {
      this.idempotencyKey = generateUuidV4();
      this.idempotencyPayloadSignature = payloadSignature;
    }
    const prepareSkills$ = this.skillApi.updateCourseSkills(courseId, skillIds);

    prepareSkills$
      .pipe(switchMap(() => this.store.startCalibration(courseId, body, this.idempotencyKey)))
      .subscribe({
        next: (run) => {
          this.idempotencyKey = generateUuidV4();
          this.idempotencyPayloadSignature = '';
          this.started.emit(run.id);
          void this.router.navigate(['/calibration/courses', courseId, 'runs', run.id]);
        },
        error: () => {
          // El store ya proyectó el problema; se conserva la Idempotency-Key para reintentos (AC-C3).
        }
      });
  }

  /** Persiste el perfil del desafío sin iniciar una corrida. */
  saveChallengeDraft(): void {
    const courseId = this.courseId();
    const challengeId = this.challengeId();
    const rubric = this.selectedRubric();
    const goldenSet = this.selectedGoldenSet();
    if (!this.canSaveChallenge() || challengeId === null || rubric === null || goldenSet === null) {
      return;
    }
    void this.subcalibrationStore.save(courseId, challengeId, {
      rubricVersionId: rubric.id,
      goldenSetVersionId: goldenSet.id,
      skillKeys: this.selectedSkillIds()
    });
  }

  /** Vuelve el wizard a su estado inicial y regenera la clave de idempotencia. */
  reset(): void {
    this.selectedRubricId.set(null);
    this.selectedGoldenSetId.set(null);
    this.selectedSkillIds.set([]);
    this.step.set(1);
    this.idempotencyKey = generateUuidV4();
    this.idempotencyPayloadSignature = '';
  }
}
