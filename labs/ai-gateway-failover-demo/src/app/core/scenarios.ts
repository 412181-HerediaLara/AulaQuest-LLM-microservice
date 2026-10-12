import { Scenario } from './models';

const success = {mode: 'success'} as const;
const providerFailure = {mode: 'http', status: 500} as const;
const capacity = {mode: 'http', status: 429} as const;

export const SCENARIOS: Scenario[] = [
  {id: 'success', label: 'Principal responde', description: 'A responde; B y C no se invocan.', programs: {'demo-a': success, 'demo-b': success, 'demo-c': success}},
  {id: 'a-b', label: 'Failover A → B', description: 'A entrega 500 y B responde.', programs: {'demo-a': providerFailure, 'demo-b': success, 'demo-c': success}},
  {id: 'a-b-c', label: 'Failover A → B → C', description: 'A falla; B limita capacidad; C responde.', programs: {'demo-a': providerFailure, 'demo-b': capacity, 'demo-c': success}},
  {id: 'exhausted', label: 'Agotamiento', description: 'Todos los candidatos fallan.', programs: {'demo-a': providerFailure, 'demo-b': capacity, 'demo-c': {mode: 'http', status: 503}}},
  {id: 'timeout', label: 'Timeout → siguiente', description: 'A demora; el backend decide si aún queda presupuesto para B.', programs: {'demo-a': {mode: 'delay', delayMs: 3200}, 'demo-b': success, 'demo-c': success}},
  {id: 'breaker', label: 'Circuit breaker OPEN', description: 'Falla A dos veces, luego el backend lo omite y usa B.', programs: {'demo-a': providerFailure, 'demo-b': success, 'demo-c': success}, primeFailures: 2},
  {id: 'recovery', label: 'Recovery HALF_OPEN', description: 'Abre A, espera la ventana configurada y prueba A de nuevo.', programs: {'demo-a': providerFailure, 'demo-b': success, 'demo-c': success}, primeFailures: 2, recovery: true},
  {id: 'evaluator', label: 'EVALUATOR sin failover', description: 'El deployment de EVALUATOR falla y no usa candidatos TUTOR.', programs: {'demo-a': providerFailure, 'demo-b': success, 'demo-c': success}, evaluator: true},
];
