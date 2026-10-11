import { describe, expect, it } from 'vitest';
import { callsAddedSince, consoleLine, journey, overlaySegments, placePopover, spotlightGeometry, summary } from './demo-presentation';
import { GatewayCall } from './models';
const call = (provider: string, outcome: string, attempts = 1): GatewayCall => ({at:'2026-10-11T18:31:00Z', provider, outcome, attempts, latency_ms:49, model:provider, function:'TUTOR'});
describe('presentación reconciliada', () => {
  it('explica A→B sin inventar C', () => { const calls = [call('demo-a','PROVIDER_ERROR'), call('demo-b','OK',2)]; expect(journey(calls).join(' ')).toContain('demo-b'); expect(journey(calls).join(' ')).not.toContain('demo-c'); expect(summary(calls).body).toContain('primer respaldo'); });
  it('explica timeout global sin fallback adicional', () => { expect(summary([call('demo-a','TIMEOUT')]).body).toContain('sin fallback adicional'); });
  it('skip no representa una invocación', () => { expect(journey([call('demo-a','BREAKER_OPEN',0),call('demo-b','OK')])[0]).toContain('no recibió una petición'); });
  it('evaluator no usa cadena tutor', () => { expect(summary([{...call('demo-a','PROVIDER_ERROR'),function:'EVALUATOR'}]).technical).toContain('SINGLE_DEPLOYMENT'); });
  it('recovery explica prueba y solicitud posterior', () => { expect(summary([call('demo-a','OK')],true).body).toContain('solicitud posterior'); });
  it('consola preserva enums en lugar de prosa interpretada', () => { expect(consoleLine(call('demo-a','BREAKER_OPEN',0))).toContain('BREAKER_OPEN · 49 ms · attempts=0'); });
  it('spotlight se mantiene dentro del viewport', () => { expect(spotlightGeometry({top:0,left:0,width:200,height:100},300,200)).toEqual({top:0,left:0,width:210,height:110}); });
  it('cuatro overlays cubren exactamente el área exterior al target', () => { const rect = {top:100,left:200,width:400,height:300}; const segments = overlaySegments(rect,1440,900); expect(segments.length).toBe(4); expect(segments.reduce((area,r) => area+r.width*r.height,0)).toBe(1440*900-400*300); for (const r of segments) { expect(r.left+r.width<=rect.left || r.left>=rect.left+rect.width || r.top+r.height<=rect.top || r.top>=rect.top+rect.height).toBe(true); } });
  it('popover usa izquierda si derecha no cabe', () => { expect(placePopover({top:50,left:500,width:100,height:80},{width:200,height:120},{width:700,height:500}).left).toBe(286); });
  it('popover hace clamp cuando ningún lado cabe', () => { const p = placePopover({top:10,left:10,width:1360,height:740},{width:310,height:200},{width:1366,height:768}); expect(p.top + 200).toBeLessThanOrEqual(752); expect(p.left).toBeGreaterThanOrEqual(16); });
  it('conserva eventos legítimos iguales en el mismo milisegundo', () => {
    const duplicate = call('demo-a', 'PROVIDER_ERROR');
    expect(callsAddedSince([duplicate], [duplicate, {...duplicate}])).toHaveLength(1);
    expect(callsAddedSince([], [duplicate, {...duplicate}])).toHaveLength(2);
  });
});
