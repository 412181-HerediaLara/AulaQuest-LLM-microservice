import { ChangeDetectionStrategy, Component, computed, inject, input, OnInit, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { GenericButton, GenericCallout, GenericCard, GenericInput, GenericStepper, GenericTextarea } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';
import type { RubricPack, RubricPackVersion } from '../models/rubric-pack.models';
import { RubricPackGoldenSetStepComponent } from './rubric-pack-golden-set-step.component';

export const RUBRIC_PACK_WIZARD_STEPS = [
  { id: 'dimensions', label: 'Dimensiones', locked: false },
  { id: 'golden-set', label: 'Golden Set', locked: true },
  { id: 'publish', label: 'Publicar', locked: true }
];

/** Wizard de un solo lugar para armar un pack de rúbrica y el Golden Set que
 * lo acompaña, sin navegar a otra ruta: el paso 2 resuelve elegir, derivar o
 * crear el Golden Set necesario (ver RubricPackGoldenSetStepComponent). */
@Component({
  selector: 'wb-rubric-pack-editor',
  imports: [RouterLink, GenericButton, GenericCallout, GenericCard, GenericInput, GenericStepper, GenericTextarea, RubricPackGoldenSetStepComponent],
  templateUrl: './rubric-pack-editor.component.html',
  styleUrl: './rubric-pack-editor.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RubricPackEditorComponent implements OnInit {
  private readonly api = inject(RubricPackApiService);
  private readonly context = inject(WorkbenchContextStore);
  private readonly router = inject(Router);

  readonly versionId = input.required<string>();
  readonly anchorLevels: readonly ('low' | 'medium' | 'high')[] = ['low', 'medium', 'high'];
  readonly anchorLabels = ['Bajo', 'Medio', 'Alto'];
  readonly steps = computed(() => RUBRIC_PACK_WIZARD_STEPS.map((item, index) => ({
    ...item,
    locked: !this.canGoTo(index + 1)
  })));
  readonly step = signal(1);

  readonly pack = signal<RubricPackVersion | null>(null);
  readonly saving = signal(false);
  readonly error = signal<string | null>(null);
  readonly selectedGoldenSetId = signal<string | null>(null);

  readonly dimensionKeys = computed(() => this.pack()?.dimensions.map((item) => item.key) ?? []);
  readonly totalWeight = computed(() => this.pack()?.dimensions.reduce((sum, item) => sum + Number(item.weight), 0) ?? 0);
  readonly duplicateKeys = computed(() => {
    const keys = this.pack()?.dimensions.map((item) => item.key.trim()).filter(Boolean) ?? [];
    return new Set(keys).size !== keys.length;
  });
  readonly dimensionsReady = computed(() => {
    const pack = this.pack();
    return pack !== null && pack.dimensions.length > 0 && Math.abs(this.totalWeight() - 100) < 0.01 && !this.duplicateKeys()
      && pack.dimensions.every((item) => completeDimension(item));
  });

  readonly isFirstStep = computed(() => this.step() === 1);
  readonly isLastStep = computed(() => this.step() === RUBRIC_PACK_WIZARD_STEPS.length);
  readonly canAdvance = computed(() => !this.isLastStep() && this.isStepComplete(this.step()));

  isStepComplete(step: number): boolean {
    switch (step) {
      case 1: return this.dimensionsReady();
      case 2: return this.selectedGoldenSetId() !== null;
      case 3: return this.pack()?.state === 'PUBLISHED';
      default: return false;
    }
  }

  canGoTo(step: number): boolean {
    if (step < 1 || step > RUBRIC_PACK_WIZARD_STEPS.length) return false;
    if (step <= this.step()) return true;
    for (let current = this.step(); current < step; current += 1) {
      if (!this.isStepComplete(current)) return false;
    }
    return true;
  }

  next(): void { if (this.canAdvance()) this.step.set(this.step() + 1); }
  back(): void { if (!this.isFirstStep()) this.step.set(this.step() - 1); }
  goTo(step: number): void { if (this.canGoTo(step)) this.step.set(step); }

  async ngOnInit(): Promise<void> { await this.load(); }

  addDimension(): void {
    this.mutate((items) => [...items, emptyDimension(items.length + 1)]);
  }

  removeDimension(index: number): void { this.mutate((items) => items.filter((_, current) => current !== index)); }

  updateDimension(index: number, field: keyof RubricPack, value: string | number): void {
    this.mutate((items) => items.map((item, current) => current === index ? { ...item, [field]: value } : item));
  }

  updateAnchor(index: number, level: 'low' | 'medium' | 'high', field: 'behavior' | 'example' | 'referenceScore', value: string | number): void {
    this.mutate((items) => items.map((item, current) => current === index
      ? { ...item, anchors: { ...item.anchors, [level]: { ...item.anchors[level], [field]: value } } } : item));
  }

  async save(): Promise<boolean> {
    const pack = this.pack();
    if (!pack || pack.state !== 'DRAFT') return false;
    this.saving.set(true); this.error.set(null);
    try {
      this.pack.set(await firstValueFrom(
        this.api.update(this.context.courseId(), pack.id, pack.revision, { name: pack.name, dimensions: pack.dimensions })
      ));
      return true;
    }
    catch {
      this.error.set('No se pudo guardar. Recargá el borrador e intentá nuevamente.');
      return false;
    }
    finally { this.saving.set(false); }
  }

  onGoldenSetReady(event: { readonly goldenSetVersionId: string }): void {
    this.selectedGoldenSetId.set(event.goldenSetVersionId);
    this.step.set(3);
  }

  async publish(): Promise<void> {
    const pack = this.pack();
    const goldenSetVersionId = this.selectedGoldenSetId();
    if (!pack || !this.isStepComplete(1) || !goldenSetVersionId) return;
    if (!(await this.save())) return;
    const current = this.pack();
    if (current) {
      try {
        this.pack.set(await firstValueFrom(
          this.api.publish(this.context.courseId(), current.id, goldenSetVersionId)
        ));
      } catch {
        this.error.set('No se pudo publicar: verificá que el Golden Set publicado tenga referencias para todas las claves.');
      }
    }
  }

  async nextVersion(): Promise<void> {
    const pack = this.pack(); if (!pack) return;
    const created = await firstValueFrom(this.api.nextVersion(this.context.courseId(), pack.id));
    await this.router.navigate(['/rubric-packs', created.id]);
  }

  async retire(): Promise<void> {
    const pack = this.pack(); if (!pack) return;
    await firstValueFrom(this.api.retire(this.context.courseId(), pack.id)); await this.router.navigate(['/rubric-packs']);
  }

  private async load(): Promise<void> {
    const pack = await firstValueFrom(this.api.get(this.context.courseId(), this.versionId()));
    this.pack.set(pack);
  }
  private mutate(change: (items: readonly RubricPack[]) => readonly RubricPack[]): void { const pack = this.pack(); if (pack?.state === 'DRAFT') this.pack.set({ ...pack, dimensions: change(pack.dimensions) }); }
}

function emptyDimension(position: number): RubricPack {
  const anchor = { behavior: '', referenceScore: 0, example: '' };
  return { key: `dimension_${position}`, label: '', criterion: '', anchors: { low: anchor, medium: { ...anchor }, high: { ...anchor } }, weight: 0 };
}

function completeDimension(dimension: RubricPack): boolean {
  const anchors = [dimension.anchors.low, dimension.anchors.medium, dimension.anchors.high];
  return dimension.key.trim().length > 0 && dimension.label.trim().length > 0
    && dimension.criterion.trim().length > 0 && dimension.weight > 0 && dimension.weight <= 100
    && anchors.every((anchor) => anchor.behavior.trim().length > 0 && anchor.example.trim().length > 0
      && Number.isInteger(Number(anchor.referenceScore)) && anchor.referenceScore >= 0 && anchor.referenceScore <= 100);
}
