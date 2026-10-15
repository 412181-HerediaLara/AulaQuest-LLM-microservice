import type { Routes } from '@angular/router';

export const RUBRICS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./feature/rubric-list-page.component').then((m) => m.RubricListPageComponent)
  },
  {
    path: ':versionId',
    loadComponent: () =>
      import('./feature/rubric-editor.component').then((m) => m.RubricEditorComponent)
  }
];
