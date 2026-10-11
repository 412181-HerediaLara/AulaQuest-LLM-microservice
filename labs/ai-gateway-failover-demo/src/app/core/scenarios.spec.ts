import { describe, expect, it } from 'vitest';
import { SCENARIOS } from './scenarios';

describe('failover scenarios', () => {
  it('covers the three real candidate outcomes', () => {
    expect(SCENARIOS.find(item => item.id === 'success')?.programs['demo-a'].mode).toBe('success');
    expect(SCENARIOS.find(item => item.id === 'a-b')?.programs['demo-a'].status).toBe(500);
    expect(SCENARIOS.find(item => item.id === 'a-b-c')?.programs['demo-b'].status).toBe(429);
  });

  it('marks breaker, recovery and evaluator explicitly', () => {
    expect(SCENARIOS.find(item => item.id === 'breaker')?.primeFailures).toBe(2);
    expect(SCENARIOS.find(item => item.id === 'recovery')?.recovery).toBe(true);
    expect(SCENARIOS.find(item => item.id === 'evaluator')?.evaluator).toBe(true);
  });
});
