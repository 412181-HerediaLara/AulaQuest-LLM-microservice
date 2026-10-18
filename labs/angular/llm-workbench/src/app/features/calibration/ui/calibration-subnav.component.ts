import { ChangeDetectionStrategy, Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { GenericTabs, type GenericTabItem } from '@2026-p4-fe/ui';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';

/** Descriptor de una pestaña secundaria del módulo Calibración. */
export interface CalibrationSubnavItem {
  readonly id: string;
  readonly label: string;
  readonly icon: string;
  readonly route: string;
}

/**
 * Contenedor del módulo Calibración.
 *
 * Aporta la barra de sub-navegación (Global, Jerárquica, Historial y
 * Asignaciones) por debajo del shell principal del Workbench, que ahora es la
 * única cabecera persistente de la aplicación.
 */
@Component({
  selector: 'wb-calibration-subnav',
  standalone: true,
  imports: [RouterOutlet, GenericTabs],
  templateUrl: './calibration-subnav.component.html',
  styleUrl: './calibration-subnav.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class CalibrationSubnavComponent {
  private readonly context = inject(WorkbenchContextStore);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  /** Las pestañas apuntan al curso elegido en el contexto, no a un curso fijo. */
  readonly tabs = computed<readonly CalibrationSubnavItem[]>(() => {
    const base = `/calibration/courses/${this.context.courseId()}`;
    return [
      { id: 'global', label: 'Calibración Global', icon: 'target', route: `${base}/wizard` },
      { id: 'hierarchical', label: 'Subcalibración Jerárquica', icon: 'ladder', route: `${base}/hierarchical` },
      { id: 'history', label: 'Historial de Corridas', icon: 'clock', route: `${base}/history` },
      { id: 'assignments', label: 'Asignaciones & Pendientes', icon: 'folder', route: `${base}/assignments` }
    ];
  });

  readonly kitTabs = computed<GenericTabItem[]>(() =>
    this.tabs().map(({ id, label }) => ({ id, label }))
  );
  readonly activeTab = signal('global');

  constructor() {
    this.syncActiveTab();
    this.router.events
      .pipe(
        filter((event): event is NavigationEnd => event instanceof NavigationEnd),
        takeUntilDestroyed(this.destroyRef)
      )
      .subscribe(() => this.syncActiveTab());
  }

  onTabChange(tab: GenericTabItem): void {
    const destination = this.tabs().find((item) => item.id === tab.id);
    if (!destination) {
      return;
    }
    this.activeTab.set(destination.id);
    void this.router.navigateByUrl(destination.route);
  }

  private syncActiveTab(): void {
    const currentUrl = this.router.url.split('?')[0];
    const active = this.tabs().find((tab) =>
      currentUrl === tab.route || currentUrl.startsWith(`${tab.route}/`)
    );
    this.activeTab.set(active?.id ?? 'global');
  }
}
