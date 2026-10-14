import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';

import { AdminCalibrationApiService } from './admin-calibration-api.service';
import type {
  GatewayBudgetFunction,
  GatewayBudgetPolicy,
  UpdateGatewayBudgetPolicyRequest
} from '../models/admin-calibration.models';

@Injectable()
export class GatewayBudgetPolicyStore {
  private readonly api = inject(AdminCalibrationApiService);
  private readonly policiesState = signal<readonly GatewayBudgetPolicy[]>([]);
  readonly policies = this.policiesState.asReadonly();
  readonly loading = signal(false);
  readonly saving = signal<GatewayBudgetFunction | null>(null);
  readonly error = signal<string | null>(null);
  readonly success = signal<string | null>(null);
  readonly isEmpty = computed(() => !this.loading() && !this.error() && this.policies().length === 0);

  load(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.listGatewayBudgetPolicies().subscribe({
      next: (policies) => {
        this.policiesState.set([...policies].sort((a, b) =>
          a.functionKey.localeCompare(b.functionKey) || b.effectiveFrom.localeCompare(a.effectiveFrom)));
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.error.set(this.describeError(error, 'No se pudo cargar el historial de presupuestos.'));
        this.loading.set(false);
      }
    });
  }

  update(functionKey: GatewayBudgetFunction, request: UpdateGatewayBudgetPolicyRequest): void {
    this.saving.set(functionKey);
    this.error.set(null);
    this.success.set(null);
    this.api.updateGatewayBudgetPolicy(functionKey, request).subscribe({
      next: (policy) => {
        this.policiesState.update((current) => [policy, ...current.filter((item) => item.policyId !== policy.policyId)]
          .sort((a, b) => a.functionKey.localeCompare(b.functionKey) || b.effectiveFrom.localeCompare(a.effectiveFrom)));
        this.success.set(`Presupuesto de ${functionKey} actualizado.`);
        this.saving.set(null);
      },
      error: (error: unknown) => {
        this.error.set(this.describeError(error, 'No se pudo guardar el presupuesto.'));
        this.saving.set(null);
      }
    });
  }

  historyFor(functionKey: GatewayBudgetFunction): readonly GatewayBudgetPolicy[] {
    return this.policies().filter((policy) => policy.functionKey === functionKey);
  }

  private describeError(error: unknown, fallback: string): string {
    if (!(error instanceof HttpErrorResponse)) return fallback;
    switch (error.status) {
      case 400: return 'El motivo del cambio es obligatorio y debe tener entre 1 y 500 caracteres.';
      case 401: return 'Tu sesión venció. Iniciá sesión como ADMIN para continuar.';
      case 403: return 'No tenés permiso para administrar el presupuesto del gateway. Se requiere ADMIN.';
      case 422: return 'La función indicada no es compatible. Solo se admiten EVALUATOR y TUTOR.';
      default: return error.status === 0 ? 'No se pudo conectar con el servidor.' : fallback;
    }
  }
}
