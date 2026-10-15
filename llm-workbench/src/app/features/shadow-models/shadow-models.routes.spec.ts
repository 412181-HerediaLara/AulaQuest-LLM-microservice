import { describe, expect, it } from 'vitest';

import { AdminCalibrationPageComponent } from './feature/admin-calibration-page.component';
import { ModelManagementPageComponent } from './feature/model-management-page.component';
import { ShadowRunsListPageComponent } from './feature/shadow-runs-list-page.component';
import { SHADOW_MODELS_ROUTES } from './shadow-models.routes';

describe('SHADOW_MODELS_ROUTES', () => {
  it('carga perezosamente las tres páginas de la feature', async () => {
    const [index, runs, admin] = SHADOW_MODELS_ROUTES;

    expect(index.path).toBe('');
    expect(runs.path).toBe('shadow-runs');
    expect(admin.path).toBe('admin');

    const load = (route: (typeof SHADOW_MODELS_ROUTES)[number]) =>
      (route.loadComponent as () => Promise<unknown>)();

    await expect(load(index)).resolves.toBe(ModelManagementPageComponent);
    await expect(load(runs)).resolves.toBe(ShadowRunsListPageComponent);
    await expect(load(admin)).resolves.toBe(AdminCalibrationPageComponent);
  });
});
