import { GatewayCall } from './models';

export interface Rect { top: number; left: number; width: number; height: number; }
export function overlaySegments(rect: Rect, width: number, height: number): Rect[] {
  return [
    {top:0,left:0,width,height:rect.top},
    {top:rect.top,left:0,width:rect.left,height:rect.height},
    {top:rect.top,left:rect.left+rect.width,width:width-rect.left-rect.width,height:rect.height},
    {top:rect.top+rect.height,left:0,width,height:height-rect.top-rect.height},
  ];
}
export function spotlightGeometry(rect: Rect, width: number, height: number): Rect {
  const left = Math.max(0, rect.left - 10), top = Math.max(0, rect.top - 10);
  return {left, top, width: Math.min(width, rect.left + rect.width + 10) - left, height: Math.min(height, rect.top + rect.height + 10) - top};
}
export function placePopover(rect: Rect, size: {width: number; height: number}, viewport: {width: number; height: number}) {
  const positions = [{left: rect.left + rect.width + 14, top: rect.top}, {left: rect.left - size.width - 14, top: rect.top}, {left: rect.left, top: rect.top + rect.height + 14}, {left: rect.left, top: rect.top - size.height - 14}];
  const fits = (p: {left: number; top: number}) => p.left >= 16 && p.top >= 16 && p.left + size.width <= viewport.width - 16 && p.top + size.height <= viewport.height - 16;
  const position = positions.find(fits) ?? positions[2];
  return {left: Math.max(16, Math.min(position.left, viewport.width - size.width - 16)), top: Math.max(16, Math.min(position.top, viewport.height - size.height - 16))};
}
export function summary(calls: GatewayCall[], recovery = false) {
  const winner = calls.find(call => call.outcome === 'OK');
  if (!calls.length) { return {title: 'Elegí un escenario para comenzar.', body: 'Ejecutá una solicitud real y seguí su recorrido.', technical: 'WAITING_FOR_REQUEST'}; }
  if (calls[0].function === 'EVALUATOR') { return {title: winner ? 'El evaluador respondió.' : 'El evaluador no pudo responder.', body: 'EVALUATOR usa un deployment único: no recorre la cadena de respaldos de TUTOR.', technical: calls[0].outcome + ' · SINGLE_DEPLOYMENT'}; }
  if (winner) { return {title: recovery ? 'A volvió a responder como principal.' : 'La solicitud pudo completarse.', body: recovery ? 'Se observó una prueba exitosa de A y otra solicitud posterior también respondió con A.' : winner.provider === 'demo-a' ? 'A respondió: no fue necesario usar respaldos.' : `El Gateway ${calls.some(c => c.outcome === 'BREAKER_OPEN') ? 'evitó temporalmente A' : 'continuó después del fallo'} y obtuvo respuesta de ${winner.provider === 'demo-b' ? 'B, el primer respaldo' : 'C, el segundo respaldo'}.`, technical: winner.provider + ' · SUCCESS' + (winner.provider !== 'demo-a' ? ' AFTER FAILOVER' : '')}; }
  if (calls.some(call => call.outcome === 'TIMEOUT')) { return {title: 'Se agotó el tiempo total.', body: 'A consumió el presupuesto global. No se observó una llamada a B; la solicitud terminó unavailable sin fallback adicional.', technical: 'TIMEOUT · GLOBAL DEADLINE EXHAUSTED'}; }
  return {title: 'Ningún candidato pudo responder.', body: 'Los candidatos observados fallaron y el Tutor terminó unavailable de forma controlada.', technical: 'EXHAUSTED · Tutor unavailable'};
}
export function journey(calls: GatewayCall[], recovery = false): string[] {
  if (!calls.length) { return []; }
  const evaluator = calls[0].function === 'EVALUATOR';
  const steps: string[] = recovery ? ['A venía fallando; se esperó la ventana configurada antes de volver a probarlo.'] : [];
  calls.forEach((call, index) => {
    const name = call.provider.replace('demo-', '').toUpperCase();
    if (call.outcome === 'BREAKER_OPEN') { steps.push(`${name} fue omitido temporalmente por Circuit Breaker: no recibió una petición (attempts=0).`); }
    else {
      const start = evaluator
        ? 'El evaluador usa un único deployment'
        : recovery && index === 0
          ? 'Después de la espera se probó nuevamente A con un probe HALF_OPEN'
          : recovery
            ? 'A se invocó nuevamente para verificar que recuperó la prioridad de principal'
            : index === 0
              ? 'La solicitud comenzó por el modelo principal A'
              : 'El Gateway continuó con el respaldo ' + name;
      steps.push(`${start} (${call.provider}).`);
      steps.push(call.outcome === 'OK' ? `${name} respondió correctamente en ${call.latency_ms} ms.` : `${name} ${call.outcome === 'TIMEOUT' ? 'agotó el tiempo disponible' : 'no respondió correctamente; el backend registró ' + call.outcome} (${call.latency_ms} ms).`);
    }
    if (calls[index + 1] && call.outcome !== 'OK') { steps.push(`La operación todavía pudo continuar: se observó que el Gateway probó el siguiente candidato, ${calls[index + 1].provider}.`); }
  });
  steps.push(summary(calls, recovery).body);
  steps.push(`Tiempo acumulado de llamadas observadas: ${calls.reduce((total, call) => total + call.latency_ms, 0)} ms. No incluye preparación ni espera de recuperación.`);
  return steps;
}
export const consoleLine = (call: GatewayCall) => `[${call.at}] ${call.provider} · ${call.outcome} · ${call.latency_ms} ms · attempts=${call.attempts}`;

/** Preserves repeated calls when the endpoint has no unique call id. */
export function callsAddedSince(before: GatewayCall[], after: GatewayCall[]): GatewayCall[] {
  const seen = new Map<string, number>();
  for (const call of before) {
    const key = callSignature(call);
    seen.set(key, (seen.get(key) ?? 0) + 1);
  }
  return after.filter(call => {
    const key = callSignature(call);
    const remaining = seen.get(key) ?? 0;
    if (remaining === 0) { return true; }
    seen.set(key, remaining - 1);
    return false;
  });
}

function callSignature(call: GatewayCall): string {
  return [call.at, call.function, call.provider, call.model, call.outcome, call.attempts, call.latency_ms].join('|');
}
