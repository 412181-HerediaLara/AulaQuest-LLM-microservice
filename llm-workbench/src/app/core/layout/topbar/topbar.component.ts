import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';

import {
  type AppearanceName,
  AppearanceService,
  GenericIconButton,
  GenericSegmented,
  type GenericSegmentedOption,
  ThemeService
} from '@2026-p4-fe/ui';

/**
 * Top bar of the shell: brand (only where the rail is hidden) and the theme and appearance
 * switches of the UI kit.
 */
@Component({
  selector: 'wb-topbar',
  imports: [RouterLink, GenericIconButton, GenericSegmented],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './topbar.component.html',
  styleUrl: './topbar.component.css'
})
export class TopbarComponent {
  private readonly themeService = inject(ThemeService);
  private readonly appearanceService = inject(AppearanceService);

  readonly homePath = input('/');

  protected readonly theme = this.themeService.theme;
  protected readonly appearance = this.appearanceService.appearance;

  protected readonly appearanceOptions = computed<GenericSegmentedOption[]>(() => [
    { value: 'arcade', label: 'Arcade' },
    { value: 'sober', label: 'Sobrio' }
  ]);

  protected toggleTheme(): void {
    this.themeService.set(this.theme() === 'dark' ? 'light' : 'dark');
  }

  protected setAppearance(appearance: string): void {
    this.appearanceService.set(appearance as AppearanceName);
  }
}
