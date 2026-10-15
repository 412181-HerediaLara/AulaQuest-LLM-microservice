import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';

import {
  GenericBadge,
  GenericButton,
  GenericCallout,
  GenericCard,
  GenericEmptyState,
  GenericPagination,
  GenericSearchField,
  GenericSegmented,
  GenericSegmentedOption,
  GenericSpinner,
  GenericViewToggle,
  ViewMode
} from '@2026-p4-fe/ui';

import { PresetStore } from '../data-access/preset.store';
import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import type { PresetSummary, PresetVisibility } from '../models/preset.models';

const VISIBILITY_OPTIONS: GenericSegmentedOption[] = [
  { value: 'ALL', label: 'Todos' },
  { value: 'PUBLIC', label: 'Públicos' },
  { value: 'COURSE', label: 'Del Curso' },
  { value: 'PRIVATE', label: 'Míos (Privados)' }
];

@Component({
  selector: 'wb-preset-catalog-page',
  standalone: true,
  imports: [
    DatePipe,
    RouterLink,
    GenericBadge,
    GenericButton,
    GenericCallout,
    GenericCard,
    GenericEmptyState,
    GenericPagination,
    GenericSearchField,
    GenericSegmented,
    GenericSpinner,
    GenericViewToggle
  ],
  templateUrl: './preset-catalog-page.component.html',
  styleUrl: './preset-catalog-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class PresetCatalogPageComponent {
  private readonly router = inject(Router);
  private readonly context = inject(WorkbenchContextStore);
  readonly store = inject(PresetStore);

  constructor() {
    effect(() => {
      this.context.courseId();
      this.context.mode();
      untracked(() => void this.store.loadPresets(0));
    });
  }

  readonly presets = this.store.filteredPresets;
  readonly loading = this.store.loading;
  readonly error = this.store.error;
  readonly feedback = this.store.feedbackMessage;
  readonly activeCourseId = this.store.activeCourseId;
  readonly total = this.store.total;
  readonly page = this.store.page;
  readonly pageSize = this.store.pageSize;
  readonly searchQuery = signal('');
  readonly selectedFilter = signal<'ALL' | PresetVisibility>('ALL');
  readonly viewMode = signal<ViewMode>('cards');
  readonly visibilityOptions = VISIBILITY_OPTIONS;

  onSearch(query: string = this.searchQuery()): void {
    this.searchQuery.set(query);
    this.store.setSearchQuery(query);
    void this.store.loadPresets(0);
  }

  onFilterChange(filter: string): void {
    if (filter !== 'ALL' && filter !== 'PUBLIC' && filter !== 'COURSE' && filter !== 'PRIVATE') return;
    this.selectedFilter.set(filter);
    this.store.setVisibilityFilter(filter);
  }

  onPageChange(page: number): void {
    void this.store.loadPresets(page);
  }

  onSelectPreset(preset: PresetSummary): void {
    void this.router.navigate(['/presets', preset.id]);
  }

  async onQuickClone(preset: PresetSummary): Promise<void> {
    const cloned = await this.store.cloneToActiveCourse(preset.id);
    if (cloned) {
      void this.router.navigate(['/rubrics', cloned.id]);
    }
  }
}
