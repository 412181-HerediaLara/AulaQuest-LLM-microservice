import { DatePipe, KeyValuePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, input, untracked } from '@angular/core';
import { Router } from '@angular/router';

import {
  GenericBackLink,
  GenericBadge,
  GenericButton,
  GenericCallout,
  GenericCard,
  GenericDisclosure,
  GenericEmptyState,
  GenericSpinner
} from '@2026-p4-fe/ui';

import { PresetStore } from '../data-access/preset.store';
import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';

@Component({
  selector: 'wb-preset-detail-page',
  standalone: true,
  imports: [
    DatePipe,
    KeyValuePipe,
    GenericBackLink,
    GenericBadge,
    GenericButton,
    GenericCallout,
    GenericCard,
    GenericDisclosure,
    GenericEmptyState,
    GenericSpinner
  ],
  templateUrl: './preset-detail-page.component.html',
  styleUrl: './preset-detail-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class PresetDetailPageComponent {
  private readonly router = inject(Router);
  private readonly context = inject(WorkbenchContextStore);
  readonly store = inject(PresetStore);
  readonly id = input.required<string>();
  readonly preset = this.store.selectedPreset;
  readonly loading = this.store.loading;
  readonly cloning = this.store.cloning;
  readonly error = this.store.error;
  readonly feedback = this.store.feedbackMessage;
  readonly canClone = this.store.canClone;

  constructor() {
    effect(() => {
      const id = this.id();
      this.context.courseId();
      this.context.mode();
      untracked(() => void this.store.selectPreset(id));
    });
  }

  goBack(): void {
    void this.router.navigate(['/presets']);
  }

  async onClonePreset(): Promise<void> {
    const cloned = await this.store.cloneToActiveCourse(this.id());
    if (cloned) {
      void this.router.navigate(['/rubrics', cloned.id]);
    }
  }
}
