import { ChangeDetectionStrategy, Component, computed, inject, input, OnDestroy, OnInit } from '@angular/core';
import { Router } from '@angular/router';
import { GenericBadge, GenericButton, GenericCard, GenericProgress } from '@2026-p4-fe/ui';

import { RubricStore } from '../data-access/rubric.store';
import { DimensionCardComponent } from '../ui/dimension-card.component';
import type { RubricDimension } from '../models/rubric.models';

@Component({
  selector: 'wb-rubric-editor',
  standalone: true,
  imports: [DimensionCardComponent, GenericBadge, GenericButton, GenericCard, GenericProgress],
  templateUrl: './rubric-editor.component.html',
  styleUrl: './rubric-editor.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class RubricEditorComponent implements OnInit, OnDestroy {
  private readonly router = inject(Router);
  readonly store = inject(RubricStore);

  readonly versionId = input.required<string>();

  readonly rubric = this.store.selectedRubric;
  readonly isDraft = computed(() => this.rubric()?.state === 'DRAFT');
  readonly totalWeight = this.store.totalWeight;
  readonly isWeightValid = this.store.isWeightValid;
  private weightUpdateTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly pendingWeightChanges = new Map<number, number>();

  ngOnInit(): void {
    void this.store.selectRubric(this.versionId());
  }

  onWeightChange(dimIndex: number, newWeight: number): void {
    this.pendingWeightChanges.set(dimIndex, newWeight);
    if (this.weightUpdateTimer !== null) clearTimeout(this.weightUpdateTimer);
    this.weightUpdateTimer = setTimeout(() => this.flushWeightChange(), 300);
  }

  ngOnDestroy(): void {
    if (this.weightUpdateTimer !== null) clearTimeout(this.weightUpdateTimer);
  }

  private flushWeightChange(): void {
    const current = this.rubric();
    this.weightUpdateTimer = null;
    if (this.pendingWeightChanges.size === 0 || !current || !this.isDraft()) return;

    const changes = new Map(this.pendingWeightChanges);
    this.pendingWeightChanges.clear();
    const updatedDimensions: RubricDimension[] = current.dimensions.map((dim, idx) => {
      const weight = changes.get(idx);
      return weight === undefined ? dim : { ...dim, weight };
    });

    void this.store.updateDimensions(this.versionId(), updatedDimensions);
  }

  onPublish(): void {
    if (this.isWeightValid() && this.isDraft()) {
      void this.store.publish(this.versionId());
    }
  }

  onCreateNextVersion(): void {
    void this.store.createNextVersion(this.versionId()).then((nextVer) => {
      void this.router.navigate(['/rubrics', nextVer.id]);
    });
  }

  goBack(): void {
    void this.router.navigate(['/rubrics']);
  }
}
