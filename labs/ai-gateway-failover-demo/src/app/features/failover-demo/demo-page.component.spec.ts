import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { FailoverApiService } from '../../core/failover-api.service';
import { DemoPageComponent } from './demo-page.component';

describe('demo: navegación y aislamiento de EVALUATOR', () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => { vi.useRealTimers(); TestBed.resetTestingModule(); });

  function createPage() {
    const evaluatorCall = {at: '2026-10-11T18:31:00Z', provider: 'demo-a', model: 'demo-a', function: 'EVALUATOR', outcome: 'PROVIDER_ERROR', attempts: 1, latency_ms: 49};
    const api = {
      ping: () => of(true), fakeState: () => of({}), resetFake: () => of({}),
      configureFake: () => of({}), bootstrap: () => of(undefined),
      evaluatorDeployments: () => of([{id: 'evaluator-a', model_id: 'demo-a'}]),
      evaluatorChat: vi.fn(() => of({})), tutorInteraction: vi.fn(() => of({})),
      calls: vi.fn().mockReturnValueOnce(of([])).mockReturnValue(of([evaluatorCall])),
    };
    TestBed.configureTestingModule({providers: [{provide: FailoverApiService, useValue: api}]});
    return {page: TestBed.runInInjectionContext(() => new DemoPageComponent()), api};
  }

  it('next/back resuelven los targets y respetan los límites del tour', () => {
    const {page} = createPage();
    page.openTour();
    expect(page.currentTour().target).toBe('tour-scenarios');
    page.previousTutorial();
    expect(page.tourStep()).toBe(0);
    page.nextTutorial();
    expect(page.currentTour().target).toBe('tour-flow');
    page.previousTutorial();
    expect(page.tourStep()).toBe(0);
    for (let index = 0; index < 12; index++) page.nextTutorial();
    expect(page.currentTour().target).toBe('tour-result');
    page.closeTour();
    expect(page.tutorialOpen()).toBe(false);
  });

  it('EVALUATOR no dispara una interacción TUTOR después del chat', async () => {
    const {page, api} = createPage();
    page.initialized.set(true);
    page.selectedId.set('evaluator');
    page.run();
    await vi.advanceTimersByTimeAsync(1000);
    expect(api.evaluatorChat).toHaveBeenCalledWith('evaluator-a');
    expect(api.tutorInteraction).not.toHaveBeenCalled();
    expect(page.result().technical).toContain('SINGLE_DEPLOYMENT');
    expect(page.running()).toBe(false);
  });
});
