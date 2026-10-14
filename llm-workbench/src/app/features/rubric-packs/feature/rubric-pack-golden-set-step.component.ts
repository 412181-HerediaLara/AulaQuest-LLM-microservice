import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, output, signal } from '@angular/core';
import { GenericButton, GenericCallout, GenericEmptyState, GenericInput } from '@2026-p4-fe/ui';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { GoldenSetStore } from '../../golden-sets/data-access/golden-set.store';
import { isGoldenSetComplete, isCaseScoreComplete } from '../../golden-sets/models/golden-set-completeness';
import type {
  CourseGoldenSetView,
  GoldenSetCaseDetail,
  GoldenSetCaseInput,
  GoldenSetDetail
} from '../../golden-sets/models/golden-set.models';
import { CaseFormDialogComponent } from '../../golden-sets/ui/case-form-dialog.component';
import { RubricPackApiService } from '../data-access/rubric-pack-api.service';

type Mode = 'select' | 'complete-cases';

/** Resuelve el Golden Set que necesita un pack de rúbrica, sin salir del
 * wizard: elegir uno ya completo, derivar y completar uno incompleto, o
 * crear uno nuevo, todo con las claves del pack ya estampadas por el
 * backend (ver CourseRubricPackService.deriveGoldenSet). */
@Component({
  selector: 'wb-rubric-pack-golden-set-step',
  standalone: true,
  imports: [GenericButton, GenericCallout, GenericEmptyState, GenericInput, CaseFormDialogComponent],
  templateUrl: './rubric-pack-golden-set-step.component.html',
  styleUrl: './rubric-pack-golden-set-step.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RubricPackGoldenSetStepComponent implements OnInit {
  private readonly context = inject(WorkbenchContextStore);
  private readonly packsApi = inject(RubricPackApiService);
  readonly store = inject(GoldenSetStore);

  readonly packVersionId = input.required<string>();
  readonly dimensionKeys = input.required<readonly string[]>();
  readonly ready = output<{ readonly goldenSetVersionId: string }>();

  readonly mode = signal<Mode>('select');
  readonly workingVersionId = signal<string | null>(null);
  readonly newGoldenSetName = signal('');
  readonly busy = signal(false);
  readonly derivingFrom = signal<string | null>(null);
  readonly error = signal<string | null>(null);
  readonly showCaseDialog = signal(false);
  readonly editingCase = signal<GoldenSetCaseDetail | null>(null);

  private readonly publishedDetails = signal<readonly GoldenSetDetail[]>([]);

  readonly publishedSets = this.store.publishedSets;
  readonly loadedAnySets = computed(() => this.store.sets().length > 0);

  readonly readySets = computed(() => {
    const keys = this.dimensionKeys();
    const details = this.publishedDetails();
    return this.publishedSets().filter((set) => {
      const detail = details.find((item) => item.id === set.id);
      return detail !== undefined && isGoldenSetComplete(detail, keys);
    });
  });

  readonly incompleteSets = computed(() => {
    const readyIds = new Set(this.readySets().map((set) => set.id));
    return this.publishedSets().filter((set) => !readyIds.has(set.id));
  });

  readonly workingDetail = computed(() => {
    const id = this.workingVersionId();
    const detail = this.store.selectedDetail();
    return id !== null && detail?.id === id ? detail : null;
  });

  readonly workingComplete = computed(() => {
    const detail = this.workingDetail();
    return detail !== null && isGoldenSetComplete(detail, this.dimensionKeys());
  });

  readonly workingCanPublish = computed(() => {
    const detail = this.workingDetail();
    const count = detail?.cases.length ?? 0;
    return detail?.state === 'DRAFT' && count >= 3 && count <= 5 && this.workingComplete();
  });

  async ngOnInit(): Promise<void> {
    await this.store.loadSets();
    await this.loadPublishedDetails();
  }

  private async loadPublishedDetails(): Promise<void> {
    const published = this.store.publishedSets();
    if (published.length === 0) {
      this.publishedDetails.set([]);
      return;
    }
    try {
      const details = await this.store.loadDetailsBatch(published.map((set) => set.id));
      this.publishedDetails.set(details);
    } catch {
      this.publishedDetails.set([]);
      this.error.set('No se pudieron cargar todos los detalles. Algunos Golden Sets pueden no estar disponibles.');
    }
  }

  selectReady(view: CourseGoldenSetView): void {
    this.ready.emit({ goldenSetVersionId: view.id });
  }

  async deriveFrom(baseId: string): Promise<void> {
    this.error.set(null);
    this.derivingFrom.set(baseId);
    try {
      const derived = await firstValueFrom(
        this.packsApi.deriveGoldenSet(this.context.courseId(), this.packVersionId(), baseId)
      );
      this.workingVersionId.set(derived.id);
      await this.store.selectSet(derived.id);
      this.mode.set('complete-cases');
    } catch (err: unknown) {
      this.error.set(err instanceof Error ? err.message : 'No se pudo derivar el Golden Set.');
    } finally {
      this.derivingFrom.set(null);
    }
  }

  async createNew(): Promise<void> {
    const name = this.newGoldenSetName().trim();
    if (!name) {
      return;
    }
    this.error.set(null);
    this.busy.set(true);
    try {
      const created = await this.store.createDraft({ name });
      this.workingVersionId.set(created.id);
      await this.store.selectSet(created.id);
      this.mode.set('complete-cases');
    } catch (err: unknown) {
      this.error.set(err instanceof Error ? err.message : 'No se pudo crear el Golden Set.');
    } finally {
      this.busy.set(false);
    }
  }

  backToSelect(): void {
    this.mode.set('select');
    this.workingVersionId.set(null);
  }

  isCaseComplete(item: GoldenSetCaseDetail): boolean {
    return isCaseScoreComplete(item.referenceScores, this.dimensionKeys());
  }

  newCase(): void {
    this.editingCase.set(null);
    this.showCaseDialog.set(true);
  }

  editCase(item: GoldenSetCaseDetail): void {
    this.editingCase.set(item);
    this.showCaseDialog.set(true);
  }

  closeCaseDialog(): void {
    this.showCaseDialog.set(false);
    this.editingCase.set(null);
  }

  async onSaveCase(event: { readonly caseId: string | null; readonly input: GoldenSetCaseInput }): Promise<void> {
    const versionId = this.workingVersionId();
    if (versionId === null) {
      return;
    }
    if (event.caseId === null) {
      await this.store.addCase(versionId, event.input);
    } else {
      await this.store.updateCase(versionId, event.caseId, event.input);
    }
    this.closeCaseDialog();
  }

  async publishWorking(): Promise<void> {
    const versionId = this.workingVersionId();
    if (versionId === null || !this.workingCanPublish()) {
      return;
    }
    await this.store.publish(versionId);
    this.ready.emit({ goldenSetVersionId: versionId });
  }
}
