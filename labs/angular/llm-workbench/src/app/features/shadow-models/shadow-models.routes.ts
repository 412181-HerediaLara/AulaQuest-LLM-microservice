import type { Routes } from '@angular/router';

export const SHADOW_MODELS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./feature/model-management-page.component').then((m) => m.ModelManagementPageComponent)
  },
  {
    path: 'shadow-runs',
    loadComponent: () =>
      import('./feature/shadow-runs-list-page.component').then((m) => m.ShadowRunsListPageComponent)
  },
  {
    path: 'admin',
    loadComponent: () =>
      import('./feature/admin-calibration-page.component').then((m) => m.AdminCalibrationPageComponent)
  }
];
