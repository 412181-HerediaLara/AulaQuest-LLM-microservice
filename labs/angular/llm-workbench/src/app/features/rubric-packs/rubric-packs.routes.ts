import type { Routes } from '@angular/router';

export const RUBRIC_PACKS_ROUTES: Routes = [
  { path: '', loadComponent: () => import('./feature/rubric-pack-list-page.component').then((m) => m.RubricPackListPageComponent) },
  { path: ':versionId', loadComponent: () => import('./feature/rubric-pack-editor.component').then((m) => m.RubricPackEditorComponent) }
];
