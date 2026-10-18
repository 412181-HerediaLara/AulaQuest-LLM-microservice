import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { GenericBadge, GenericButton, GenericCard, GenericEmptyState, GenericInput, GenericPagination, GenericSearchField, GenericSegmented, GenericSpinner, GenericViewToggle, type GenericSegmentedOption } from '@2026-p4-fe/ui';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { DateEsPipe } from '../../../shared/pipes/date-es.pipe';
import { GoldenSetStore } from '../data-access/golden-set.store';
import { InteractionMiningPanelComponent } from '../ui/interaction-mining-panel.component';
import type { CourseGoldenSetView, EligibleInteraction } from '../models/golden-set.models';

@Component({
  selector: 'wb-golden-set-list-page',
  standalone: true,
  imports: [InteractionMiningPanelComponent, DateEsPipe, GenericBadge, GenericButton, GenericCard, GenericEmptyState, GenericInput, GenericPagination, GenericSearchField, GenericSegmented, GenericSpinner, GenericViewToggle],
  templateUrl: './golden-set-list-page.component.html',
  styleUrl: './golden-set-list-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class GoldenSetListPageComponent {
  private readonly router = inject(Router);
  private readonly context = inject(WorkbenchContextStore);
  readonly store = inject(GoldenSetStore);

  readonly sets = this.store.sets;
  readonly interactions = this.store.eligibleInteractions;
  readonly loading = this.store.loading;

  readonly showCreateForm = signal(false);
  readonly newSetName = signal('');
  readonly query = signal('');
  readonly stateFilter = signal<'ALL' | 'DRAFT' | 'PUBLISHED'>('ALL');
  readonly viewMode = signal<'cards' | 'list'>('cards');
  readonly page = signal(0);
  readonly pageSize = signal(6);
  readonly pageSizeOptions = [6, 12, 24];
  readonly filterOptions: GenericSegmentedOption[] = [
    { value: 'ALL', label: 'Todos' },
    { value: 'PUBLISHED', label: 'Publicados' },
    { value: 'DRAFT', label: 'Borradores' }
  ];
  readonly groups = computed(() => {
    const query = this.query().trim().toLocaleLowerCase();
    const filter = this.stateFilter();
    const grouped = new Map<string, CourseGoldenSetView[]>();
    for (const set of this.sets()) {
      if (query && !set.name.toLocaleLowerCase().includes(query)) continue;
      if (filter !== 'ALL' && set.state !== filter) continue;
      const group = grouped.get(set.familyId) ?? [];
      group.push(set);
      grouped.set(set.familyId, group);
    }
    return Array.from(grouped.values()).map((versions) => ({
      name: versions[0]?.name ?? 'Golden Set',
      versions: [...versions].sort((a, b) => b.version - a.version)
    }));
  });
  readonly visibleGroups = computed(() => this.groups().slice(this.page() * this.pageSize(), (this.page() + 1) * this.pageSize()));

  setFilter(value: string): void {
    this.stateFilter.set(value === 'DRAFT' || value === 'PUBLISHED' ? value : 'ALL');
    this.page.set(0);
  }

  setQuery(value: string): void {
    this.query.set(value);
    this.page.set(0);
  }

  constructor() {
    effect(() => {
      this.context.mode();
      this.context.courseId();
      void this.store.loadSets();
      void this.store.loadEligibleInteractions();
    });
  }

  onSelectSet(set: CourseGoldenSetView): void {
    void this.router.navigate(['/golden-sets', set.id]);
  }

  onCreateDraft(): void {
    const name = this.newSetName().trim();
    if (!name) return;

    void this.store
      .createDraft({ name })
      .then((created) => {
        this.newSetName.set('');
        this.showCreateForm.set(false);
        void this.router.navigate(['/golden-sets', created.id]);
      })
      .catch(() => {
        // El banner RFC 7807 global ya muestra el error 403/500/etc.
      });
  }

  onPromoteInteraction(interaction: EligibleInteraction): void {
    const defaultName = `Golden Set - Minería Desafío ${interaction.challengeName}`;
    void this.store.createDraft({ name: defaultName })
      .then((created) => this.router.navigate(['/golden-sets', created.id]))
      .catch(() => {
        // El banner global informa el error; no se crea ningún caso sin revisión docente.
      });
  }
}
