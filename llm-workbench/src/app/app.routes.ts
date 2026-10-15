import type { Routes } from '@angular/router';

/**
 * Rutas raíz del Workbench.
 *
 * `WorkbenchShellComponent` actúa como contenedor raíz (`layout route`) de los
 * cinco módulos. Al colgar de él las pestañas principales, la barra de
 * navegación y el contexto LIVE/MOCK permanecen montados durante toda la
 * navegación en lugar de destruirse al entrar a cada feature.
 */
export const routes: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./features/shell/workbench-shell.component').then((m) => m.WorkbenchShellComponent),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'calibration' },
      {
        path: 'calibration',
        loadChildren: () =>
          import('./features/calibration/calibration.routes').then((m) => m.CALIBRATION_ROUTES)
      },
      {
        path: 'golden-sets',
        loadChildren: () =>
          import('./features/golden-sets/golden-sets.routes').then((m) => m.GOLDEN_SETS_ROUTES)
      },
      {
        path: 'rubrics',
        loadChildren: () =>
          import('./features/rubrics/rubrics.routes').then((m) => m.RUBRICS_ROUTES)
      },
      {
        path: 'rubric-packs',
        loadChildren: () =>
          import('./features/rubric-packs/rubric-packs.routes').then((m) => m.RUBRIC_PACKS_ROUTES)
      },
      {
        path: 'presets',
        loadChildren: () =>
          import('./features/presets/presets.routes').then((m) => m.PRESETS_ROUTES)
      },
      {
        path: 'skills',
        loadChildren: () =>
          import('./features/skills/skills.routes').then((m) => m.SKILLS_ROUTES)
      },
      {
        path: 'models',
        loadChildren: () =>
          import('./features/shadow-models/shadow-models.routes').then(
            (m) => m.SHADOW_MODELS_ROUTES
          )
      },
      { path: '**', redirectTo: 'calibration' }
    ]
  }
];
