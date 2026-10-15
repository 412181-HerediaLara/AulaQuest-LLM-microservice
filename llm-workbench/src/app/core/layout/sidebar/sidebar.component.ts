import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import {
  injectCurrentUrl,
  isNavItemActive,
  type NavItem,
  type WorkbenchNavigation
} from '../navigation/navigation';

/**
 * Full-height icon rail of the shell (desktop): brand, the main destinations and, at the
 * bottom, the configuration sections. Rail items use the UI kit's `tpi-rail-item`.
 * TODO(ui-kit#36): replace with `GenericSidebar` once the kit ships it.
 */
@Component({
  selector: 'wb-sidebar',
  imports: [NgTemplateOutlet, RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './sidebar.component.html',
  styleUrl: './sidebar.component.css'
})
export class SidebarComponent {
  readonly navigation = input.required<WorkbenchNavigation>();

  private readonly url = injectCurrentUrl();

  protected readonly homePath = computed(() => this.navigation().primary[0]?.path ?? '/');

  protected isActive(item: NavItem): boolean {
    return isNavItemActive(item, this.url());
  }
}
