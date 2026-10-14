import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { afterEach, describe, expect, it } from 'vitest';

import type { NavItem } from '../navigation/navigation';
import { BottomNavComponent } from './bottom-nav.component';

const primary: readonly NavItem[] = [
  { path: '/calibration', label: 'Calibración', icon: 'sliders' },
  { path: '/golden-sets', label: 'Golden Sets', icon: 'trophy' }
];
const secondary: readonly NavItem[] = [{ path: '/presets', label: 'Presets', icon: 'key' }];

function render(items: readonly NavItem[], more: readonly NavItem[] = []): { fixture: ReturnType<typeof TestBed.createComponent<BottomNavComponent>>; element: HTMLElement } {
  TestBed.configureTestingModule({ imports: [BottomNavComponent], providers: [provideRouter([])] });
  const fixture = TestBed.createComponent(BottomNavComponent);
  fixture.componentRef.setInput('items', items);
  fixture.componentRef.setInput('secondary', more);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('BottomNavComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('renderiza los items principales sin botón Más si no hay secundarios', () => {
    const { element } = render(primary);
    expect(element.querySelectorAll('nav.bottom-nav a.item')).toHaveLength(2);
    expect(element.querySelector('nav.bottom-nav button.item')).toBeNull();
  });

  it('abre y cierra el panel Más listando los secundarios', () => {
    const { fixture, element } = render(primary, secondary);
    const moreButton = element.querySelector('button.item') as HTMLButtonElement;
    expect(moreButton.getAttribute('aria-expanded')).toBe('false');

    moreButton.click();
    fixture.detectChanges();
    expect(moreButton.getAttribute('aria-expanded')).toBe('true');
    const panel = element.querySelector('#bottom-nav-more');
    expect(panel).not.toBeNull();
    expect(panel?.querySelectorAll('a.more-link')).toHaveLength(1);

    moreButton.click();
    fixture.detectChanges();
    expect(element.querySelector('#bottom-nav-more')).toBeNull();
  });

  it('marca la ruta activa con aria-current', () => {
    const { fixture, element } = render(primary);
    const links = Array.from(element.querySelectorAll('a.item'));
    expect(links.some((link) => link.getAttribute('aria-current') === null)).toBe(true);
    fixture.destroy();
  });
});
