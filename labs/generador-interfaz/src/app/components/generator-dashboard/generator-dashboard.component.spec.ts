import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { describe, expect, it, vi } from 'vitest';
import { GeneratorService } from '../../services/generator.service';
import { GeneratorDashboardComponent } from './generator-dashboard.component';

describe('GeneratorDashboardComponent', () => {
  let component: GeneratorDashboardComponent;
  let fixture: ComponentFixture<GeneratorDashboardComponent>;
  let mockService: Partial<GeneratorService>;

  beforeEach(async () => {
    mockService = {
      ping: vi.fn().mockReturnValue(of(true)),
      checkModelAssignment: vi.fn().mockReturnValue(of(true)),
      listGenerationRequests: vi.fn().mockReturnValue(of([])),
    };

    await TestBed.configureTestingModule({
      imports: [GeneratorDashboardComponent],
      providers: [
        { provide: GeneratorService, useValue: mockService },
        provideHttpClient(),
        provideHttpClientTesting(),
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(GeneratorDashboardComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('debe crearse e inicializar estado de conexión y asignación', () => {
    expect(component).toBeTruthy();
    expect(component.serviceConnected()).toBe(true);
    expect(component.modelAssigned()).toBe(true);
  });
});
