import { describe, expect, it } from 'vitest';
import { candidateRole, STATUS_MESSAGES } from './human-messages';

describe('human gateway vocabulary', () => {
  it('explains technical statuses before exposing their enum', () => {
    expect(STATUS_MESSAGES.SKIPPED.title).toContain('evitó');
    expect(STATUS_MESSAGES.SKIPPED.technical).toContain('BREAKER_OPEN');
    expect(STATUS_MESSAGES.TIMEOUT.description).toContain('operación');
  });
  it('assigns a human role to every candidate', () => {
    expect(candidateRole('demo-a')).toBe('Modelo principal');
    expect(candidateRole('demo-c')).toBe('Segundo modelo de respaldo');
  });
});
