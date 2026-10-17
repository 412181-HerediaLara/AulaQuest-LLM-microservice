import { Routes } from '@angular/router';

import { DEFAULT_COURSE_COHORTE_ID } from '../../core/config/workbench-config';
import { courseFromRouteGuard } from './course-from-route.guard';

/**
 * Subrutas del Tab Calibración.
 *
 * El `WorkbenchShellComponent` ahora vive como contenedor raíz en
 * `app.routes.ts`; aquí sólo se monta la barra de sub-navegación específica de
 * Calibración (`CalibrationSubnavComponent`) para no duplicar el shell.
 */
export const CALIBRATION_ROUTES: Routes = [
  {
    path: '',
    // Las rutas `courses/:courseId/*` fijan el curso del contexto antes de cargar sus datos.
    canActivateChild: [courseFromRouteGuard],
    loadComponent: () =>
      import('./ui/calibration-subnav.component').then((m) => m.CalibrationSubnavComponent),
    children: [
      {
        path: '',
        pathMatch: 'full',
        redirectTo: `courses/${DEFAULT_COURSE_COHORTE_ID}/wizard`
      },
      {
        path: 'courses/:courseId/wizard',
        loadComponent: () =>
          import('./feature/calibration-wizard.component').then((m) => m.CalibrationWizardComponent),
        data: { warningLimitTokens: 8_000 }
      },
      {
        path: 'courses/:courseId/runs',
        loadComponent: () =>
          import('./feature/calibration-runs-list.component').then(
            (m) => m.CalibrationRunsListComponent
          )
      },
      {
        path: 'courses/:courseId/runs/:runId',
        loadComponent: () =>
          import('./feature/calibration-run-detail.component').then(
            (m) => m.CalibrationRunDetailComponent
          )
      },
      {
        path: 'courses/:courseId/active',
        loadComponent: () =>
          import('./ui/active-calibration-panel.component').then(
            (m) => m.ActiveCalibrationPanelComponent
          )
      },
      {
        // Sin desafío en la URL: la pantalla lista los desafíos del curso y el docente elige uno.
        path: 'courses/:courseId/hierarchical',
        pathMatch: 'full',
        loadComponent: () =>
          import('./feature/hierarchical-calibration.component').then(
            (m) => m.HierarchicalCalibrationComponent
          ),
        data: { title: 'Subcalibración jerárquica por desafío' }
      },
      {
        path: 'courses/:courseId/hierarchical/:challengeId',
        loadComponent: () =>
          import('./feature/hierarchical-calibration.component').then(
            (m) => m.HierarchicalCalibrationComponent
          ),
        data: { title: 'Subcalibración jerárquica por desafío' }
      },
      {
        path: 'courses/:courseId/assignments',
        loadComponent: () =>
          import('./feature/calibration-assignments-page.component').then(
            (m) => m.CalibrationAssignmentsPageComponent
          )
      },
      {
        path: 'courses/:courseId/history',
        loadComponent: () =>
          import('./feature/calibration-runs-list.component').then(
            (m) => m.CalibrationRunsListComponent
          )
      }
    ]
  }
];
