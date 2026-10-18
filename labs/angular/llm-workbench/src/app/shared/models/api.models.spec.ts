import { describe, expect, it } from 'vitest';

import {
  CALIBRATION_RUN_STATES,
  TERMINAL_CALIBRATION_RUN_STATES,
  isCalibrationRunState,
  isTerminalCalibrationRunState
} from './api.models';

describe('api.models · estados de corrida', () => {
  it('reconoce todos los estados declarados y rechaza los que no lo son', () => {
    for (const state of CALIBRATION_RUN_STATES) {
      expect(isCalibrationRunState(state)).toBe(true);
    }

    expect(isCalibrationRunState('DONE')).toBe(false);
    expect(isCalibrationRunState('')).toBe(false);
    expect(isCalibrationRunState(42)).toBe(false);
    expect(isCalibrationRunState(null)).toBe(false);
    expect(isCalibrationRunState(undefined)).toBe(false);
  });

  it('identifica únicamente los estados terminales', () => {
    for (const state of TERMINAL_CALIBRATION_RUN_STATES) {
      expect(isTerminalCalibrationRunState(state)).toBe(true);
    }

    expect(isTerminalCalibrationRunState('QUEUED')).toBe(false);
    expect(isTerminalCalibrationRunState('RUNNING')).toBe(false);
  });

  it('declara CANCELLED como terminal aunque la operación esté diferida', () => {
    expect(TERMINAL_CALIBRATION_RUN_STATES).toContain('CANCELLED');
    expect(CALIBRATION_RUN_STATES).toHaveLength(5);
  });
});
