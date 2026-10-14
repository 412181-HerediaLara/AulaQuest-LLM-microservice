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
