import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject, of } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { AttemptCloseDraft, HttpExchange } from '../../models/evaluador.models';
import { EvaluadorApiService } from '../../services/evaluador-api.service';
import { exchangeOf, fakeApi } from '../../testing/fake-api';
import { EvaluadorDashboardComponent } from './evaluador-dashboard.component';

/** Deja terminar las promesas que la pantalla lanza al abrir. */
const settle = (): Promise<void> => new Promise(resolve => setTimeout(resolve, 0));

const draft: AttemptCloseDraft = {
  attemptId: '11111111-1111-4111-8111-111111111111',
  courseCohortId: 'c-1',
  learnerId: 'l-1',
  transcript: [{ role: 'student', content: 'hola' }],
};

describe('EvaluadorDashboardComponent', () => {
  let api: ReturnType<typeof fakeApi>;
  let fixture: ComponentFixture<EvaluadorDashboardComponent>;
  let dashboard: EvaluadorDashboardComponent;

  beforeEach(async () => {
    localStorage.clear();
    api = fakeApi();
    await TestBed.configureTestingModule({
      imports: [EvaluadorDashboardComponent],
      providers: [{ provide: EvaluadorApiService, useValue: api }],
    }).compileComponents();
    fixture = TestBed.createComponent(EvaluadorDashboardComponent);
    dashboard = fixture.componentInstance;
    fixture.detectChanges();
    await settle();
  });

  afterEach(() => fixture.destroy());

  const text = (): string => {
    fixture.detectChanges();
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  };

  it('al abrir revisa la salud y carga las lecturas', () => {
    expect(api.ping).toHaveBeenCalled();
    expect(api.bridgeHealth).toHaveBeenCalled();
    expect(api.read).toHaveBeenCalledTimes(7);
    expect(dashboard.health().every(h => h.state === 'up')).toBe(true);
  });

  it('éxito: publica una vez y queda esperando el puntaje', async () => {
    await dashboard.publishAttempt(draft);

    expect(api.publish).toHaveBeenCalledTimes(1);
    expect(dashboard.liveStatus()).toContain('Publicado');
    expect(dashboard.liveProblem()).toBeNull();
    expect(dashboard.liveMessage()?.attemptId).toBe(draft.attemptId);
  });

  for (const [status, expected] of [
    [400, 'La solicitud tiene datos inválidos'],
    [429, 'Demasiadas solicitudes'],
    [503, 'El servicio falló'],
  ] as const) {
    it(`${status}: muestra el aviso, no se congela y no reenvía sola`, async () => {
      api.publish.mockReturnValue(of(exchangeOf(status, null, 'kafka')));

      await dashboard.publishAttempt(draft);
      await settle();

      expect(api.publish).toHaveBeenCalledTimes(1);
      expect(dashboard.liveSubmitting()).toBe(false);
      expect(dashboard.liveMessage()).toBeNull();
      expect(dashboard.liveProblem()?.status).toBe(status);
      expect(text()).toContain(expected);
    });
  }

  it('un segundo clic mientras publica no duplica la publicación', async () => {
    const pending = new Subject<HttpExchange>();
    api.publish.mockReturnValue(pending);

    const first = dashboard.publishAttempt(draft);
    await dashboard.publishAttempt(draft);
    pending.next(exchangeOf(200, {}, 'kafka'));
    pending.complete();
    await first;

    expect(api.publish).toHaveBeenCalledTimes(1);
  });

  it('cerrar el aviso de error lo oculta', async () => {
    api.publish.mockReturnValue(of(exchangeOf(500, null, 'kafka')));
    await dashboard.publishAttempt(draft);

    dashboard.liveProblem.set(null);

    expect(text()).not.toContain('El servicio falló');
  });

  it('un escenario en curso no se vuelve a lanzar', async () => {
    dashboard.scenarioStates.set({ valido: 'running' });

    expect(await dashboard.runScenario('valido')).toBe(false);
    expect(api.publish).not.toHaveBeenCalled();
  });

  it('la salud marca la dependencia caída', async () => {
    api.bridgeHealth.mockReturnValue(of(exchangeOf(0, null, 'kafka')));
    const fresh = TestBed.createComponent(EvaluadorDashboardComponent);
    await settle();

    expect(fresh.componentInstance.health()[1]).toEqual({ label: 'puente Kafka', state: 'down', detail: 'sin conexión' });
    fresh.destroy();
  });

  it('el filtro por grupo deja solo los escenarios de ese grupo', () => {
    dashboard.groupFilter.set('Sin evidencia');

    expect(dashboard.visibleScenarios().map(v => v.scenario.id)).toEqual(['chat-vacio', 'sin-ayuda', 'chat-mixto']);
  });
});
