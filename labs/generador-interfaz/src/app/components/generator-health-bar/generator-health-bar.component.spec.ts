import { ComponentFixture, TestBed } from '@angular/core/testing';
import { describe, expect, it } from 'vitest';
import { GeneratorHealthBarComponent } from './generator-health-bar.component';

describe('GeneratorHealthBarComponent', () => {
  let component: GeneratorHealthBarComponent;
  let fixture: ComponentFixture<GeneratorHealthBarComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [GeneratorHealthBarComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(GeneratorHealthBarComponent);
    component = fixture.componentInstance;
    fixture.componentRef.setInput('serviceConnected', true);
    fixture.componentRef.setInput('modelAssigned', true);
    fixture.detectChanges();
  });

  it('debe crearse correctamente', () => {
    expect(component).toBeTruthy();
  });

  it('calcula tono y etiqueta de salud en verde cuando conectado', () => {
    expect(component.healthTone()).toBe('green');
    expect(component.healthLabel()).toBe('llm-service conectado');
  });

  it('calcula tono en rojo cuando desconectado', () => {
    fixture.componentRef.setInput('serviceConnected', false);
    fixture.detectChanges();

    expect(component.healthTone()).toBe('red');
    expect(component.healthLabel()).toBe('llm-service desconectado');
  });
});
