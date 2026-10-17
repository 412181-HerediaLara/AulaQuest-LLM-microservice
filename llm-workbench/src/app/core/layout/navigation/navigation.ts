import { inject, type Signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router } from '@angular/router';

import { filter, map } from 'rxjs';

/** One destination of the Workbench navigation. */
export interface NavItem {
  readonly path: string;
  readonly label: string;
  /** Sprite glyph id without the `nav-` prefix (see `NavIconSpriteComponent`). */
  readonly icon: string;
}

/** Main destinations (design) and the rest of the sections (configuration). */
export interface WorkbenchNavigation {
  readonly primary: readonly NavItem[];
  readonly secondary: readonly NavItem[];
}

export const WORKBENCH_NAVIGATION: WorkbenchNavigation = {
  primary: [
    { path: '/calibration', label: 'Calibración', icon: 'sliders' },
    { path: '/golden-sets', label: 'Golden Sets', icon: 'trophy' },
    { path: '/rubrics', label: 'Rúbricas', icon: 'report' },
    { path: '/rubric-packs', label: 'Packs de rúbrica', icon: 'book' }
  ],
  secondary: [
    { path: '/presets', label: 'Presets', icon: 'key' },
    { path: '/skills', label: 'Skills', icon: 'sparkle' },
    { path: '/models', label: 'Modelos y Shadow', icon: 'bot' }
  ]
};

/** True when `url` is the item path or any route below it. */
export function isNavItemActive(item: NavItem, url: string): boolean {
  const path = url.split(/[?#]/)[0];
  return path === item.path || path.startsWith(`${item.path}/`);
}

/** Current router URL as a signal; call in an injection context. */
export function injectCurrentUrl(): Signal<string> {
  const router = inject(Router);
  return toSignal(
    router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => router.url)
    ),
    { initialValue: router.url }
  );
}
