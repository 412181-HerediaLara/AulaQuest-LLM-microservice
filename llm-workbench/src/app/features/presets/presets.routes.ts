import type { Routes } from '@angular/router';

export const PRESETS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./feature/preset-catalog-page.component').then(
        (m) => m.PresetCatalogPageComponent
      )
  },
  {
    path: ':id',
    loadComponent: () =>
      import('./feature/preset-detail-page.component').then(
        (m) => m.PresetDetailPageComponent
      )
  }
];
