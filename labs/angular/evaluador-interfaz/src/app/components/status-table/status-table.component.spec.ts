import { TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { STATUS_ROWS } from '../../scenarios/demo-content';
import { StatusTableComponent } from './status-table.component';

describe('StatusTableComponent', () => {
  it('una fila por funcionalidad, con su estado', () => {
    const fixture = TestBed.createComponent(StatusTableComponent);
    fixture.componentRef.setInput('rows', STATUS_ROWS);
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).querySelectorAll('tbody tr').length).toBe(STATUS_ROWS.length);
    expect(fixture.componentInstance.look({ state: 'parcial', feature: '', detail: '', where: '' }).text).toBe('Parcial');
  });
});
