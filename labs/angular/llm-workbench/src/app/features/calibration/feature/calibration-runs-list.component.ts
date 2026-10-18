import {
  ChangeDetectionStrategy,
  Component,
  OnDestroy,
  computed,
  effect,
  inject,
  signal,
  untracked
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { GenericButton, GenericEmptyState, GenericPagination, GenericSegmented, GenericSpinner } from '@2026-p4-fe/ui';
import { Subscription } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { ProblemBannerComponent } from '../../../core/ui/problem-banner.component';
import { StatusBadgeComponent } from '../../../core/ui/status-badge.component';
import { DateEsPipe } from '../../../shared/pipes/date-es.pipe';
import { CalibrationStore } from '../data-access/calibration-store';
import type { CalibrationProblem, CalibrationRun } from '../models/calibration.models';
import { StabilityGroupsComponent } from '../ui/stability-groups.component';

/** Filtros de estado ofrecidos por el historial de corridas. */
export type RunStateFilter = 'ALL' | 'QUEUED' | 'RUNNING' | 'PASSED' | 'FAILED';

/** Texto de cada filtro, coherente con las insignias de estado. */
export const RUN_STATE_FILTER_LABELS: Readonly<Record<RunStateFilter, string>> = {
  ALL: 'Todas',
  QUEUED: 'En cola',
  RUNNING: 'En ejecución',
  PASSED: 'Aprobadas',
  FAILED: 'No aprobadas'
};

/** Orden estable de los filtros en la barra de navegación. */
export const RUN_STATE_FILTERS: readonly RunStateFilter[] = [
  'ALL',
  'QUEUED',
  'RUNNING',
  'PASSED',
  'FAILED'
];

/**
 * Historial de corridas de calibración del curso actual.
 *
 * Consume `CalibrationStore.runs()` (alimentado por
 * `GET /courses/{id}/calibrations`) y `stabilityGroups()`, y proyecta el estado
 * con filtros locales por estado. El componente es autocontenido: carga sus
 * datos al construirse leyendo el `courseId` del `WorkbenchContextStore`, sin
 * `input()` de datos, para poder testearse con el harness de inyección pura.
 */
@Component({
  selector: 'wb-calibration-runs-list',
  standalone: true,
  imports: [
    RouterLink,
    GenericButton,
    GenericEmptyState,
    GenericPagination,
    GenericSegmented,
    GenericSpinner,
    StatusBadgeComponent,
    ProblemBannerComponent,
    DateEsPipe,
    StabilityGroupsComponent
  ],
  templateUrl: './calibration-runs-list.component.html',
  styleUrl: './calibration-runs-list.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationRunsListComponent implements OnDestroy {
  private readonly store = inject(CalibrationStore);
  private readonly context = inject(WorkbenchContextStore);
  private subscriptions = new Subscription();

  /** Opciones de filtro visibles. */
  readonly filters = RUN_STATE_FILTERS;
  readonly filterLabels = RUN_STATE_FILTER_LABELS;
  readonly filterOptions = computed(() => this.filters.map((value) => ({ value, label: this.filterLabels[value], count: this.counts()[value] })));

  private readonly filterState = signal<RunStateFilter>('ALL');
  private readonly dismissedState = signal(false);
  private readonly pageState = signal(0);
  private readonly pageSize = 20;

  /** Filtro de estado aplicado. */
  readonly filter = this.filterState.asReadonly();
  /** Hay una operación en curso. */
  readonly loading = this.store.loading;
  /** Página actual del historial paginado real (`GET /calibration-history`). */
  readonly history = this.store.history;
  /** Corridas de la página actual del historial. */
  readonly runs = computed<readonly CalibrationRun[]>(() => this.store.history()?.items ?? []);
  /** Página actual (0-indexed). */
  readonly page = this.pageState.asReadonly();
  /** Total de corridas en el historial completo del curso (todas las páginas). */
  readonly totalElements = computed(() => this.store.history()?.totalElements ?? 0);
  /** Hay página siguiente. */
  readonly hasNextPage = computed(
    () => (this.page() + 1) * this.pageSize < this.totalElements()
  );
  /** Hay página anterior. */
  readonly hasPreviousPage = computed(() => this.page() > 0);
  /** Grupos de estabilidad del curso. */
  readonly stabilityGroups = this.store.stabilityGroups;

  /** Error visible (ocultable por el usuario). */
  readonly error = computed<CalibrationProblem | null>(() =>
    this.dismissedState() ? null : this.store.error()
  );

  /** Corridas que cumplen el filtro seleccionado. */
  readonly filteredRuns = computed<readonly CalibrationRun[]>(() => {
    const filter = this.filterState();
    const all = this.runs();
    return filter === 'ALL' ? all : all.filter((run) => run.state === filter);
  });

  /** Conteo de corridas por estado (para la barra de filtros). */
  readonly counts = computed<Readonly<Record<RunStateFilter, number>>>(() => {
    const all = this.runs();
    return {
      ALL: all.length,
      QUEUED: all.filter((run) => run.state === 'QUEUED').length,
      RUNNING: all.filter((run) => run.state === 'RUNNING').length,
      PASSED: all.filter((run) => run.state === 'PASSED').length,
      FAILED: all.filter((run) => run.state === 'FAILED').length
    };
  });

  /** El curso tiene corridas. */
  readonly hasRuns = computed(() => this.runs().length > 0);
  /** El filtro seleccionado tiene resultados. */
  readonly hasFilteredRuns = computed(() => this.filteredRuns().length > 0);
  /** Hay grupos de estabilidad. */
  readonly hasStabilityGroups = computed(
    () => this.store.stabilityGroups().length > 0
  );

  constructor() {
    effect(() => {
      this.context.courseId();
      this.context.mode();
      untracked(() => {
        this.pageState.set(0);
        this.load();
      });
    });
  }

  /**
   * Carga la página actual del historial paginado real y los grupos de
   * estabilidad del curso actual.
   *
   * La estabilidad se pide primero y el historial al final: cada comando del
   * store limpia `error` al arrancar, por lo que el fallo de la carga primaria
   * (historial) es el que prevalece en el banner. Un fallo de red también queda
   * publicado por el `problem-detail.interceptor` en el banner global del shell.
   */
  load(): void {
    this.subscriptions.unsubscribe();
    this.subscriptions = new Subscription();
    this.dismissedState.set(false);
    this.subscriptions.add(
      this.store.loadStabilityGroups(this.context.courseId()).subscribe({
        error: () => {
          /* El error ya quedó proyectado en `store.error`. */
        }
      })
    );
    this.subscriptions.add(
      this.store.loadHistory(this.context.courseId(), this.pageState(), this.pageSize).subscribe({
        error: () => {
          /* El error ya quedó proyectado en `store.error`. */
        }
      })
    );
  }

  /** Recarga la página actual del historial. */
  refresh(): void {
    this.load();
  }

  /** Avanza a la página siguiente del historial, si existe. */
  nextPage(): void {
    if (this.hasNextPage()) {
      this.pageState.set(this.page() + 1);
      this.load();
    }
  }

  /** Retrocede a la página anterior del historial, si existe. */
  previousPage(): void {
    if (this.hasPreviousPage()) {
      this.pageState.set(this.page() - 1);
      this.load();
    }
  }

  /**
   * Aplica un filtro de estado. El filtro opera solo sobre la página cargada:
   * el historial paginado no trae todas las corridas a la vez, así que el
   * conteo de "ALL" y por estado refleja únicamente la página actual.
   */
  setFilter(filter: RunStateFilter): void {
    this.filterState.set(filter);
  }

  onFilterChange(filter: string): void {
    if (this.filters.includes(filter as RunStateFilter)) {
      this.setFilter(filter as RunStateFilter);
    }
  }

  onPageChange(page: number): void {
    this.pageState.set(page);
    this.load();
  }

  /** Oculta el banner de error actual. */
  dismissError(): void {
    this.dismissedState.set(true);
  }

  /** Ruta absoluta al monitor de la corrida (deep-link de A05). */
  runMonitorLink(run: CalibrationRun): readonly string[] {
    return ['/calibration', 'courses', run.courseId, 'runs', run.id];
  }

  /** Abrevia un UUID para mostrarlo sin romper la tabla. */
  shortId(id: string): string {
    return id.length > 8 ? `${id.slice(0, 8)}…` : id;
  }

  ngOnDestroy(): void {
    this.subscriptions.unsubscribe();
  }
}
