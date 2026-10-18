import { ChangeDetectionStrategy, Component, computed, inject, input, OnInit, signal } from '@angular/core';
import { Router } from '@angular/router';

import { KeyValuePipe } from '@angular/common';
import { GenericBadge, GenericButton, GenericCallout, GenericCard, GenericEmptyState, GenericSpinner } from '@2026-p4-fe/ui';

import { generateUuidV4 } from '../../../core/util/uuid';
import { GoldenSetStore } from '../data-access/golden-set.store';
import { CaseFormDialogComponent } from '../ui/case-form-dialog.component';
import { BatchImportDialogComponent } from '../ui/batch-import-dialog.component';
import type { GoldenSetCaseDetail, GoldenSetCaseInput } from '../models/golden-set.models';

@Component({
  selector: 'wb-golden-set-editor',
  standalone: true,
  imports: [KeyValuePipe, CaseFormDialogComponent, BatchImportDialogComponent, GenericBadge, GenericButton, GenericCallout, GenericCard, GenericEmptyState, GenericSpinner],
  templateUrl: './golden-set-editor.component.html',
  styleUrl: './golden-set-editor.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class GoldenSetEditorComponent implements OnInit {
  private readonly router = inject(Router);
  readonly store = inject(GoldenSetStore);

  readonly versionId = input.required<string>();

  readonly showCaseDialog = signal(false);
  readonly showImportDialog = signal(false);
  readonly importError = signal<string | null>(null);
  readonly editingCase = signal<GoldenSetCaseDetail | null>(null);

  readonly detail = this.store.selectedDetail;
  readonly cases = computed(() => this.detail()?.cases ?? []);
  readonly isDraft = computed(() => this.detail()?.state === 'DRAFT');

  /** Regla de negocio: entre 3 y 5 casos para publicar */
  readonly canPublish = computed(() => {
    const count = this.cases().length;
    return this.isDraft() && count >= 3 && count <= 5;
  });

  ngOnInit(): void {
    void this.store.selectSet(this.versionId());
  }

  async onSaveCase(event: { readonly caseId: string | null; readonly input: GoldenSetCaseInput }): Promise<void> {
    if (event.caseId === null) {
      await this.store.addCase(this.versionId(), event.input);
    } else {
      await this.store.updateCase(this.versionId(), event.caseId, event.input);
    }
    this.editingCase.set(null);
    this.showCaseDialog.set(false);
  }

  editCase(item: GoldenSetCaseDetail): void {
    this.editingCase.set(item);
    this.showCaseDialog.set(true);
  }

  newCase(): void {
    this.editingCase.set(null);
    this.showCaseDialog.set(true);
  }

  closeCaseDialog(): void {
    this.showCaseDialog.set(false);
    this.editingCase.set(null);
  }

  onImportBatch(event: { format: 'JSON'; rows: readonly Record<string, unknown>[] }): void {
    this.importError.set(null);
    const key = generateUuidV4();

    void this.store
      .createAndValidateBatch(this.versionId(), event.format, event.rows, key)
      .then(async (batch) => {
        if (batch.state !== 'READY') {
          this.importError.set(
            `El lote quedó en estado ${batch.state}. Corregí las filas y volvé a intentar.`
          );
          return;
        }
        await this.store.commitBatch(batch.id, this.versionId());
        this.showImportDialog.set(false);
      })
      .catch((error: unknown) => {
        this.importError.set(error instanceof Error ? error.message : 'No se pudo completar la importación.');
      });
  }

  onPublish(): void {
    if (this.canPublish()) {
      void this.store.publish(this.versionId());
    }
  }

  goBack(): void {
    void this.router.navigate(['/golden-sets']);
  }
}
