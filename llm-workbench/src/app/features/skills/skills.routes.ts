import type { Routes } from '@angular/router';

export const SKILLS_ROUTES: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./feature/skill-catalog-page.component').then((m) => m.SkillCatalogPageComponent)
  }
];
