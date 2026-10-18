import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { afterEach, describe, expect, it } from 'vitest';

import {
  injectCurrentUrl,
  isNavItemActive,
  WORKBENCH_NAVIGATION,
  type NavItem
} from './navigation';

const item: NavItem = { path: '/golden-sets', label: 'Golden Sets', icon: 'trophy' };

describe('isNavItemActive', () => {
  it('marca activo el path exacto y sus subrutas', () => {
    expect(isNavItemActive(item, '/golden-sets')).toBe(true);
    expect(isNavItemActive(item, '/golden-sets/gs-1')).toBe(true);
  });

  it('ignora query string y fragmento al comparar', () => {
    expect(isNavItemActive(item, '/golden-sets?tab=1#top')).toBe(true);
  });

  it('no marca activo un prefijo parcial ni otra ruta', () => {
    expect(isNavItemActive(item, '/golden-set')).toBe(false);
    expect(isNavItemActive(item, '/rubrics')).toBe(false);
  });
});

describe('WORKBENCH_NAVIGATION', () => {
  it('expone destinos principales y de configuración', () => {
    expect(WORKBENCH_NAVIGATION.primary.length).toBeGreaterThan(0);
    expect(WORKBENCH_NAVIGATION.secondary.length).toBeGreaterThan(0);
  });
});

describe('injectCurrentUrl', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('sigue la URL del router como señal', async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([{ path: 'golden-sets/:id', children: [] }])]
    });
    const router = TestBed.inject(Router);
    const url = TestBed.runInInjectionContext(() => injectCurrentUrl());

    expect(url()).toBe('/');

    await router.navigateByUrl('/golden-sets/gs-1');
    expect(url()).toBe('/golden-sets/gs-1');
  });
});
