import { describe, expect, it } from 'vitest';

import { buildProblemDetail, humanMessageFor, isKnownProblemCode } from './problem-detail.model';

describe('problem detail helpers', () => {
  it('prefers the request_id echoed in the response body', () => {
    expect(buildProblemDetail({ status: 400, body: { status: 400, request_id: 'server-req' }, requestId: 'client-req' }).requestId)
      .toBe('server-req');
  });

  it('translates an unavailable provider as a temporary failure and suggests retrying', () => {
    const problem = buildProblemDetail({
      status: 503,
      body: { status: 503, provider_code: 'PROVIDER_HTTP_503' }
    });

    expect(humanMessageFor(problem)).toBe(
      'El proveedor no está disponible temporalmente. Reintentá la operación en unos minutos.'
    );
  });

  it('does not treat inherited object properties as known problem codes', () => {
    expect(isKnownProblemCode('toString')).toBe(false);
    expect(isKnownProblemCode('constructor')).toBe(false);
    expect(humanMessageFor({ status: 400, code: 'toString' })).toBe(
      'Ocurrió un error inesperado. Reintentá la operación o revisá los logs de correlación.'
    );
  });
});

describe('buildProblemDetail', () => {
  it('ignora campos vacíos o de tipo incorrecto y cae al status de entrada', () => {
    const problem = buildProblemDetail({
      status: 500,
      body: {
        status: 200,
        detail: '',
        title: 42,
        code: '',
        error: 'boom',
        providerCode: 'PROVIDER_HTTP_400',
        requestId: '',
        missing_references: [1, 2, 3]
      }
    });

    expect(problem.status).toBe(500);
    expect(problem.detail).toBeUndefined();
    expect(problem.title).toBeUndefined();
    expect(problem.code).toBeUndefined();
    expect(problem.error).toBe('boom');
    expect(problem.providerCode).toBe('PROVIDER_HTTP_400');
    expect(problem.requestId).toBeUndefined();
    expect(problem.missing_references).toBeUndefined();
  });

  it('normaliza body no-objeto y usa el instance/requestId provistos', () => {
    const problem = buildProblemDetail({
      status: 404,
      body: 'texto plano',
      requestId: 'req-1',
      instance: '/ruta'
    });

    expect(problem).toMatchObject({ status: 404, requestId: 'req-1', instance: '/ruta' });
  });

  it('lee missingReferences en camelCase y filtra los no-string', () => {
    const problem = buildProblemDetail({
      status: 403,
      body: { missingReferences: ['a', 5, 'b'] }
    });

    expect(problem.missing_references).toEqual(['a', 'b']);
  });
});

describe('humanMessageFor', () => {
  it('devuelve cadena vacía para problemas nulos o indefinidos', () => {
    expect(humanMessageFor(null)).toBe('');
    expect(humanMessageFor(undefined)).toBe('');
  });

  it('anexa las referencias faltantes al mensaje base', () => {
    expect(humanMessageFor({
      status: 409,
      code: 'CALIBRATION_ACTIVATION_CONFLICT',
      missing_references: ['rubricVersionId']
    })).toBe(
      'La confirmación de migración quedó obsoleta. Volvé a generar el preview antes de activar. Referencias faltantes: rubricVersionId.'
    );
  });

  it('prioriza el mensaje del proveedor y traduce todas las categorías', () => {
    const expected: ReadonlyArray<readonly [string, string]> = [
      ['PROVIDER_HTTP_400', 'El proveedor rechazó la solicitud'],
      ['PROVIDER_INVALID_REQUEST', 'El proveedor rechazó la solicitud'],
      ['PROVIDER_HTTP_401', 'El proveedor rechazó la credencial'],
      ['PROVIDER_HTTP_403', 'El proveedor rechazó la credencial'],
      ['PROVIDER_AUTHENTICATION_FAILED', 'El proveedor rechazó la credencial'],
      ['PROVIDER_HTTP_404', 'El modelo ya no está disponible'],
      ['PROVIDER_MODEL_NOT_FOUND', 'El modelo ya no está disponible'],
      ['PROVIDER_HTTP_429', 'El proveedor alcanzó su cuota'],
      ['PROVIDER_HTTP_503', 'El proveedor no está disponible temporalmente']
    ];

    for (const [providerCode, fragment] of expected) {
      expect(humanMessageFor({ status: 502, providerCode, code: 'GENERIC_ERROR' })).toContain(fragment);
    }
  });

  it('cae al detail, al title o al mensaje por defecto según disponibilidad', () => {
    expect(humanMessageFor({ status: 400, detail: 'detalle crudo' })).toBe('detalle crudo');
    expect(humanMessageFor({ status: 400, title: 'título crudo' })).toBe('título crudo');
    expect(humanMessageFor({ status: 400 })).toContain('Ocurrió un error inesperado');
    expect(humanMessageFor({ status: 401 })).toContain('Tu sesión de laboratorio no está activa');
  });

  it('ignora códigos desconocidos no-string', () => {
    expect(isKnownProblemCode(5)).toBe(false);
    expect(isKnownProblemCode(null)).toBe(false);
    expect(humanMessageFor({ status: 400, code: 'CODIGO_INEXISTENTE', detail: 'detalle' })).toBe('detalle');
  });
});
