import type { Routes } from '@angular/router';

export const GOLDEN_SETS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./feature/golden-set-list-page.component').then((m) => m.GoldenSetListPageComponent)
  },
  {
    path: ':versionId',
    loadComponent: () =>
      import('./feature/golden-set-editor.component').then((m) => m.GoldenSetEditorComponent)
  }
];
