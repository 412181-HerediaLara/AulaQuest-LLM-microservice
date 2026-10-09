import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { GenerationStatusCardComponent } from './generation-status-card.component';

describe('GenerationStatusCardComponent', () => {
  let component: GenerationStatusCardComponent;
  let fixture: ComponentFixture<GenerationStatusCardComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [GenerationStatusCardComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(GenerationStatusCardComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
  });

  it('asigna tonos correctos según el estado del pedido', () => {
    expect(component.toneForState('SUBMITTED')).toBe('cyan');
    expect(component.toneForState('IN_PROGRESS')).toBe('gold');
    expect(component.toneForState('READY')).toBe('green');
    expect(component.toneForState('FAILED')).toBe('red');
  });

  it('muestra estado vacío si status es null', () => {
    fixture.componentRef.setInput('status', null);
    fixture.detectChanges();
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('.empty-state')).toBeTruthy();
  });
});
