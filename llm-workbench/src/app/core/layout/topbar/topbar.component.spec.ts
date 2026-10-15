import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { afterEach, describe, expect, it } from 'vitest';

import { TopbarComponent } from './topbar.component';

function render(homePath = '/'): { fixture: ReturnType<typeof TestBed.createComponent<TopbarComponent>>; element: HTMLElement } {
  TestBed.configureTestingModule({ imports: [TopbarComponent], providers: [provideRouter([])] });
  const fixture = TestBed.createComponent(TopbarComponent);
  fixture.componentRef.setInput('homePath', homePath);
  fixture.detectChanges();
  return { fixture, element: fixture.nativeElement as HTMLElement };
}

describe('TopbarComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('muestra el home configurado y las opciones de apariencia', () => {
    const { element } = render('/inicio');
    expect(element.querySelector('a.tpi-brand')?.getAttribute('href')).toBe('/inicio');
    const segmented = (element as HTMLElement).querySelector('generic-segmented');
    expect(segmented).not.toBeNull();
  });

  it('alterna el tema y cambia la apariencia', () => {
    const { fixture } = render();
    const component = fixture.componentInstance as unknown as {
      theme: () => string;
      toggleTheme: () => void;
      setAppearance: (value: string) => void;
      appearance: () => string;
    };
    const before = component.theme();
    component.toggleTheme();
    expect(component.theme()).not.toBe(before);

    component.setAppearance('sober');
    expect(component.appearance()).toBe('sober');

    const segmented = fixture.debugElement.query(By.css('generic-segmented'));
    segmented.triggerEventHandler('valueChange', 'arcade');
    expect(component.appearance()).toBe('arcade');

    const iconButton = fixture.debugElement.query(By.css('button'));
    (iconButton.nativeElement as HTMLElement).click();
    expect(component.theme()).not.toBe('sober');
  });
});
