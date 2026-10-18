import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { afterEach, describe, expect, it } from 'vitest';

import { WORKBENCH_NAVIGATION, type WorkbenchNavigation } from '../navigation/navigation';
import { SidebarComponent } from './sidebar.component';

async function render(navigation: WorkbenchNavigation, url = '/'): Promise<{ fixture: ReturnType<typeof TestBed.createComponent<SidebarComponent>>; element: HTMLElement; router: Router }> {
  TestBed.configureTestingModule({
    imports: [SidebarComponent],
    providers: [provideRouter([
      { path: 'golden-sets', children: [] },
      { path: 'golden-sets/:id', children: [] }
    ])]
  });
  const router = TestBed.inject(Router);
  if (url !== '/') {
    await router.navigateByUrl(url);
  }
  const fixture = TestBed.createComponent(SidebarComponent);
  fixture.componentRef.setInput('navigation', navigation);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement, router };
}

describe('SidebarComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('renderiza destinos principales y de configuración', async () => {
    const { element } = await render(WORKBENCH_NAVIGATION);
    expect(element.querySelectorAll('ul.group li')).toHaveLength(
      WORKBENCH_NAVIGATION.primary.length + WORKBENCH_NAVIGATION.secondary.length
    );
    expect(element.querySelector('a.brand')?.getAttribute('aria-label')).toBe('Inicio del Workbench');
    expect(element.querySelector('ul.secondary')).not.toBeNull();
  });

  it('marca con aria-current la ruta activa', async () => {
    const { element } = await render(WORKBENCH_NAVIGATION, '/golden-sets/gs-9');
    const active = Array.from(element.querySelectorAll('a.tpi-rail-item'))
      .filter((link) => link.getAttribute('aria-current') === 'page');
    expect(active).toHaveLength(1);
    expect(active[0]?.getAttribute('aria-label')).toBe('Golden Sets');
  });

  it('omite el bloque de configuración cuando no hay secundarios y usa / como home', async () => {
    const { element } = await render({ primary: [], secondary: [] });
    expect(element.querySelector('ul.secondary')).toBeNull();
    expect(element.querySelector('a.brand')?.getAttribute('href')).toBe('/');
  });
});
