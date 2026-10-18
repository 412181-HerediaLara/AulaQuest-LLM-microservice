import { TestBed } from '@angular/core/testing';
import { afterEach, describe, expect, it } from 'vitest';

import { NavIconSpriteComponent } from './nav-icon-sprite.component';

describe('NavIconSpriteComponent', () => {
  afterEach(() => TestBed.resetTestingModule());

  it('expone el sprite SVG con los símbolos de navegación', () => {
    const fixture = TestBed.createComponent(NavIconSpriteComponent);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('svg')).not.toBeNull();
    expect(element.querySelectorAll('symbol').length).toBeGreaterThan(10);
    expect(element.querySelector('#nav-home')).not.toBeNull();
    expect(element.querySelector('#nav-more')).not.toBeNull();
  });
});
