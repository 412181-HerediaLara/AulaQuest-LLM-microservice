import { describe, expect, it } from 'vitest';

import { RunStatePipe } from './run-state.pipe';

describe('RunStatePipe', () => {
  const pipe = new RunStatePipe();

  it('traduce cada estado conocido a su etiqueta en español', () => {
    expect(pipe.transform('QUEUED')).toBe('En cola');
    expect(pipe.transform('RUNNING')).toBe('En ejecución');
    expect(pipe.transform('PASSED')).toBe('Aprobada');
    expect(pipe.transform('FAILED')).toBe('Fallida');
    expect(pipe.transform('CANCELLED')).toBe('Cancelada');
  });

  it('devuelve "Desconocido" para estados ausentes o vacíos', () => {
    expect(pipe.transform(null)).toBe('Desconocido');
    expect(pipe.transform(undefined)).toBe('Desconocido');
    expect(pipe.transform('')).toBe('Desconocido');
  });

  it('deja pasar un estado no reconocido tal cual', () => {
    expect(pipe.transform('SOMETHING_ELSE')).toBe('SOMETHING_ELSE');
  });
});
