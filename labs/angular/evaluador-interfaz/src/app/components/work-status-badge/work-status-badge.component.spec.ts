import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { WorkStatusBadgeComponent } from './work-status-badge.component';

describe('WorkStatusBadgeComponent', () => {
  const render = (state: string, label: string | null = null) => {
    const fixture = TestBed.createComponent(WorkStatusBadgeComponent);
    fixture.componentRef.setInput('state', state);
    fixture.componentRef.setInput('label', label);
    fixture.detectChanges();
    return fixture;
  };

  it('cada estado tiene su texto y su tono', () => {
    expect(render('idle').componentInstance.text()).toBe('sin ejecutar');
    expect(render('running').componentInstance.tone()).toBe('cyan');
    expect(render('ok').componentInstance.tone()).toBe('green');
    expect(render('fail').componentInstance.text()).toBe('✘ falla');
  });

  it('un texto propio reemplaza al del estado', () => {
    expect(render('ok', '3 de 3 anda').componentInstance.text()).toBe('3 de 3 anda');
  });

  it('se anuncia como estado', () => {
    const el = render('running').nativeElement as HTMLElement;

    expect(el.querySelector('[role="status"]')?.getAttribute('data-state')).toBe('running');
  });
});
