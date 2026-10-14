import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom, type Observable } from 'rxjs';
import { GenericBadge, GenericButton, GenericCallout, GenericCard, GenericDisclosure, GenericEmptyState } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { buildProblemDetail, humanMessageFor } from '../../../core/http/problem-detail.model';
import { RubricApiService } from '../../rubrics/data-access/rubric-api.service';
import { GoldenSetApiService } from '../../golden-sets/data-access/golden-set-api.service';
import type { CourseGoldenSetView } from '../../golden-sets/models/golden-set.models';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import type { RubricPack, RubricPackVersion } from '../models/rubric-pack.models';

const MODULAR_DIMENSION_KEYS: Readonly<Record<string, string>> = {
  AUTONOMY: 'autonomy',
  CLARITY: 'clarity',
  PROGRESSION: 'progression',
  COMPLIANCE: 'compliance',
  EFFICIENCY: 'efficiency'
};

@Component({
  selector: 'wb-rubric-pack-list-page',
  imports: [GenericBadge, GenericButton, GenericCallout, GenericCard, GenericDisclosure, GenericEmptyState],
  templateUrl: './rubric-pack-list-page.component.html',
  styleUrl: './rubric-pack-list-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RubricPackListPageComponent {
  private readonly api = inject(RubricPackApiService);
  private readonly rubrics = inject(RubricApiService);
  private readonly goldenSets = inject(GoldenSetApiService);
  private readonly context = inject(WorkbenchContextStore);
  private readonly router = inject(Router);
  readonly packs = signal<readonly RubricPackVersion[]>([]);
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);
  readonly sets = signal<readonly CourseGoldenSetView[]>([]);
  readonly cards = computed(() => this.packs().map((pack) => packCard(pack, this.sets())));

  constructor() {
    effect(() => {
      this.context.mode();
      this.context.courseId();
      void this.load();
    });
  }

  async create(): Promise<void> {
    const name = nextAvailableName('Nuevo pack', this.packs());
    await this.runCreate(() => this.api.create(this.context.courseId(), { name, dimensions: [] }));
  }

  async createFromInstitutional(): Promise<void> {
    await this.runCreate(async () => {
      const courseId = this.context.courseId();
      const source = (await firstValueFrom(this.rubrics.listRubrics(courseId)))
        .find((rubric) => rubric.state === 'PUBLISHED');
      if (!source) throw new Error('No hay una rúbrica publicada para usar como base.');
      const detail = await firstValueFrom(this.rubrics.getRubricDetail(courseId, source.id));
      const dimensions = detail.dimensions.map((dimension): RubricPack => ({
        ...dimension,
        key: MODULAR_DIMENSION_KEYS[String(dimension.key)] ?? String(dimension.key).toLowerCase()
      }));
      const name = nextAvailableName(`${detail.name} · pack modular`, this.packs());
      return this.api.create(courseId, { name, dimensions });
    });
  }

  open(pack: RubricPackVersion): void { void this.router.navigate(['/rubric-packs', pack.id]); }

  async createVersion(pack: RubricPackVersion, event: Event): Promise<void> {
    event.stopPropagation();
    this.error.set(null);
    try {
      const created = await firstValueFrom(this.api.nextVersion(this.context.courseId(), pack.id));
      await this.router.navigate(['/rubric-packs', created.id]);
    } catch {
      this.error.set('No se pudo crear una nueva versión del pack. Intentá nuevamente.');
    }
  }

  async retire(pack: RubricPackVersion, event: Event): Promise<void> {
    event.stopPropagation();
    this.error.set(null);
    try {
      await firstValueFrom(this.api.retire(this.context.courseId(), pack.id));
      await this.load();
    } catch {
      this.error.set('No se pudo retirar el pack. Intentá nuevamente.');
    }
  }

  private async load(): Promise<void> {
    this.loading.set(true);
    try {
      const courseId = this.context.courseId();
      const [packs, sets] = await Promise.all([
        firstValueFrom(this.api.list(courseId)),
        firstValueFrom(this.goldenSets.listGoldenSets(courseId))
      ]);
      this.packs.set(packs);
      this.sets.set(sets);
    }
    finally { this.loading.set(false); }
  }

  private async runCreate(create: () => Observable<RubricPackVersion> | Promise<Observable<RubricPackVersion>>): Promise<void> {
    this.error.set(null);
    try {
      const request = await create();
      const created = await firstValueFrom(request);
      await this.router.navigate(['/rubric-packs', created.id]);
    } catch (err: unknown) {
      if (err instanceof HttpErrorResponse) {
        const problem = buildProblemDetail({ status: err.status, body: err.error });
        this.error.set(humanMessageFor(problem));
      } else {
        this.error.set('No se pudo crear el pack. Revisá los datos e intentá nuevamente.');
      }
    }
  }
}

type PackCard = RubricPackVersion & {
  readonly goldenSetStatus: 'SIN ASIGNAR' | 'EN PREPARACIÓN' | 'LISTO' | 'INCOMPATIBLE';
  readonly readiness: string;
  readonly nextAction: string;
};

function packCard(pack: RubricPackVersion, sets: readonly CourseGoldenSetView[]): PackCard {
  const dimensionsReady = pack.dimensions.length > 0
    && pack.dimensions.every((dimension) => dimension.key.trim() && dimension.label.trim() && dimension.criterion.trim())
    && pack.dimensions.reduce((total, dimension) => total + Number(dimension.weight), 0) === 100;
  const related = sets.find((set) => set.preparedForRubricVersionId === pack.id);
  const compatible = related?.preparedDimensionKeys !== undefined
    && related.preparedDimensionKeys.length === pack.dimensions.length
    && related.preparedDimensionKeys.every((key) => pack.dimensions.some((dimension) => dimension.key === key));
  const goldenSetStatus = related === undefined
    ? 'SIN ASIGNAR'
    : related.state === 'DRAFT' ? 'EN PREPARACIÓN'
    : compatible ? 'LISTO' : 'INCOMPATIBLE';
  const readiness = !dimensionsReady
    ? 'Faltan dimensiones completas y ponderaciones que sumen 100 %.'
    : goldenSetStatus !== 'LISTO'
      ? `Golden Set: ${goldenSetStatus.toLowerCase()}.`
      : pack.state === 'PUBLISHED' ? 'Listo para calibrar.' : 'Listo para publicar.';
  const nextAction = !dimensionsReady ? 'Completar dimensiones' : goldenSetStatus !== 'LISTO'
    ? 'Preparar Golden Set' : pack.state === 'PUBLISHED' ? 'Ver calibración' : 'Publicar pack';
  return { ...pack, goldenSetStatus, readiness, nextAction };
}

function nextAvailableName(base: string, packs: readonly RubricPackVersion[]): string {
  const names = new Set(packs.map((pack) => pack.name));
  if (!names.has(base)) {
    return base;
  }
  for (let index = 2; ; index += 1) {
    const candidate = `${base} ${index}`;
    if (!names.has(candidate)) {
      return candidate;
    }
  }
}
