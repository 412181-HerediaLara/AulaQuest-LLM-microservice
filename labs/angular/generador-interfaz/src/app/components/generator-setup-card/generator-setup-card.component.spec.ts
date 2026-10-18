import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { GeneratorSetupCardComponent } from './generator-setup-card.component';

describe('GeneratorSetupCardComponent', () => {
  let component: GeneratorSetupCardComponent;
  let fixture: ComponentFixture<GeneratorSetupCardComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [GeneratorSetupCardComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(GeneratorSetupCardComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
  });

  it('muestra texto correcto según estado de asignación', () => {
    expect(component.buttonText()).toBe('Asignar fake-generator a generator');

    fixture.componentRef.setInput('assigned', true);
    fixture.detectChanges();
    expect(component.buttonText()).toBe('Reasignar fake-generator a generator');

    fixture.componentRef.setInput('isAssigning', true);
    fixture.detectChanges();
    expect(component.buttonText()).toBe('Asignando modelo…');
  });
});
