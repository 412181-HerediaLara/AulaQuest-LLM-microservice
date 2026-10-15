import { ChangeDetectionStrategy, Component, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { injectCurrentUrl, isNavItemActive, type NavItem } from '../navigation/navigation';

/**
 * Bottom tab bar that replaces the rail on small screens (≤ 820px). The configuration
 * sections sit behind a "more" button, so every section stays reachable without the rail.
 */
@Component({
  selector: 'wb-bottom-nav',
  imports: [RouterLink],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './bottom-nav.component.html',
  styleUrl: './bottom-nav.component.css'
})
export class BottomNavComponent {
  readonly items = input.required<readonly NavItem[]>();
  readonly secondary = input<readonly NavItem[]>([]);
  protected readonly moreOpen = signal(false);

  private readonly url = injectCurrentUrl();

  protected isActive(item: NavItem): boolean {
    return isNavItemActive(item, this.url());
  }
}
