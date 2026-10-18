import { ChangeDetectionStrategy, Component, ElementRef, inject, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';

import { filter, skip } from 'rxjs';

import { WorkbenchContextBarComponent } from '../../core/context/workbench-context-bar.component';
import { LabSessionService } from '../../core/lab-session/lab-session.service';
import { WorkbenchContextStore } from '../../core/context/workbench-context.store';
import { BottomNavComponent } from '../../core/layout/bottom-nav/bottom-nav.component';
import { NavIconSpriteComponent } from '../../core/layout/nav-icon-sprite/nav-icon-sprite.component';
import { WORKBENCH_NAVIGATION } from '../../core/layout/navigation/navigation';
import { SidebarComponent } from '../../core/layout/sidebar/sidebar.component';
import { TopbarComponent } from '../../core/layout/topbar/topbar.component';
import { ProblemBannerComponent } from '../../core/ui/problem-banner.component';

/**
 * Shell of every Workbench route, laid out like the platform frontend: full-height icon
 * rail on the left, top bar, the session context strip and the active feature underneath.
 * On small screens the rail becomes a bottom tab bar.
 */
@Component({
  selector: 'wb-workbench-shell',
  imports: [
    RouterOutlet,
    NavIconSpriteComponent,
    SidebarComponent,
    TopbarComponent,
    BottomNavComponent,
    WorkbenchContextBarComponent,
    ProblemBannerComponent
  ],
  templateUrl: './workbench-shell.component.html',
  styleUrl: './workbench-shell.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class WorkbenchShellComponent {
  private readonly store = inject(WorkbenchContextStore);
  private readonly router = inject(Router);
  private readonly session = inject(LabSessionService);
  private readonly main = viewChild.required<ElementRef<HTMLElement>>('main');

  protected readonly navigation = WORKBENCH_NAVIGATION;
  protected readonly problem = this.store.activeProblem;
  /** Cambia con la identidad: recrea el outlet para que la pantalla vuelva a pedir sus datos. */
  protected readonly sessionEpoch = this.session.epoch;

  constructor() {
    // After each in-app navigation, start keyboard and screen reader users at the new content.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        skip(1),
        takeUntilDestroyed()
      )
      .subscribe(() => this.main().nativeElement.focus({ preventScroll: true }));
  }

  /** Moves focus to the page content so the next Tab starts there, not in the rail. */
  protected skipToMain(event: Event): void {
    event.preventDefault();
    this.main().nativeElement.focus();
  }

  protected dismissProblem(): void {
    this.store.clearActiveProblem();
  }
}
