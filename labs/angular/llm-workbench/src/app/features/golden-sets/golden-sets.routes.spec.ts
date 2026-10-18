import { describe, expect, it } from 'vitest';

import { GOLDEN_SETS_ROUTES } from './golden-sets.routes';

describe('GOLDEN_SETS_ROUTES', () => {
  it('declara la lista y el editor como rutas lazy', () => {
    expect(GOLDEN_SETS_ROUTES.map((route) => route.path)).toEqual(['', ':versionId']);
  });

  it('carga el componente de lista bajo demanda', async () => {
    const component = await GOLDEN_SETS_ROUTES[0]?.loadComponent?.();
    expect((component as { name: string }).name).toContain('GoldenSetListPageComponent');
  });

  it('carga el componente del editor bajo demanda', async () => {
    const component = await GOLDEN_SETS_ROUTES[1]?.loadComponent?.();
    expect((component as { name: string }).name).toContain('GoldenSetEditorComponent');
  });
});
