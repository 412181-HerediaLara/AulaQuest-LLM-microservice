import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { GenericButton, GenericCallout, GenericCard, GenericInput, GenericTextarea } from '@2026-p4-fe/ui';

import type { GatewayBudgetFunction, GatewayBudgetPolicy } from '../models/admin-calibration.models';
import { GatewayBudgetPolicyStore } from '../data-access/gateway-budget-policy.store';

@Component({
  selector: 'wb-gateway-budget-policy-panel',
  standalone: true,
  imports: [DatePipe, GenericButton, GenericCallout, GenericCard, GenericInput, GenericTextarea],
  providers: [GatewayBudgetPolicyStore],
  templateUrl: './gateway-budget-policy-panel.component.html',
  styleUrl: './gateway-budget-policy-panel.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class GatewayBudgetPolicyPanelComponent {
  readonly store = inject(GatewayBudgetPolicyStore);
  readonly calls = signal<Record<GatewayBudgetFunction, string>>({ EVALUATOR: '', TUTOR: '' });
  readonly tokens = signal<Record<GatewayBudgetFunction, string>>({ EVALUATOR: '', TUTOR: '' });
  readonly cost = signal<Record<GatewayBudgetFunction, string>>({ EVALUATOR: '', TUTOR: '' });
  readonly reason = signal<Record<GatewayBudgetFunction, string>>({ EVALUATOR: '', TUTOR: '' });
  readonly validation = signal<Record<GatewayBudgetFunction, string>>({ EVALUATOR: '', TUTOR: '' });
  // Lista fija de funciones del panel. Si el backend llegara a admitir una tercera
  // función de presupuesto, esta pantalla no la listaría ni la mostraría: solo
  // renderiza (y valida) EVALUATOR y TUTOR.
  readonly functions: readonly GatewayBudgetFunction[] = ['EVALUATOR', 'TUTOR'];

  constructor() {
    // Este effect() solo HIDRATA los inputs con la política vigente cuando los tres
    // campos de la función están vacíos. Es intencional: si el usuario ya escribió
    // algo (aunque la política se recargue o llegue después), no se pisa lo que tipeó.
    effect(() => {
      for (const key of this.functions) {
        const current = this.current(key);
        if (current && this.calls()[key] === '' && this.tokens()[key] === '' && this.cost()[key] === '') {
          this.calls.update((state) => ({ ...state, [key]: String(current.maxCalls) }));
          this.tokens.update((state) => ({ ...state, [key]: String(current.maxTokens) }));
          this.cost.update((state) => ({ ...state, [key]: String(current.maxCostUsd) }));
        }
      }
    });
    this.store.load();
  }

  current(key: GatewayBudgetFunction): GatewayBudgetPolicy | undefined {
    return this.store.historyFor(key).find((policy) => policy.effectiveTo === null);
  }

  submit(key: GatewayBudgetFunction): void {
    const calls = this.calls()[key].trim();
    const tokens = this.tokens()[key].trim();
    const cost = this.cost()[key].trim();
    const reason = this.reason()[key].trim();
    let message = '';
    if (!/^\d+$/.test(calls) || !Number.isSafeInteger(Number(calls))) message = 'Las llamadas deben ser un entero mayor o igual a 0.';
    else if (!/^\d+$/.test(tokens) || !Number.isSafeInteger(Number(tokens))) message = 'Los tokens deben ser un entero mayor o igual a 0.';
    else if (!/^(?:\d+)(?:\.\d{1,6})?$/.test(cost) || !Number.isFinite(Number(cost))) message = 'El costo debe ser un número mayor o igual a 0, con hasta 6 decimales.';
    else if (!reason || reason.length > 500) message = 'El motivo es obligatorio y admite hasta 500 caracteres.';
    this.validation.update((state) => ({ ...state, [key]: message }));
    if (message) return;
    this.store.update(key, { maxCalls: Number(calls), maxTokens: Number(tokens), maxCostUsd: Number(cost), reason });
  }

  setField(field: 'calls' | 'tokens' | 'cost' | 'reason', key: GatewayBudgetFunction, value: string): void {
    const target = field === 'calls' ? this.calls : field === 'tokens' ? this.tokens : field === 'cost' ? this.cost : this.reason;
    target.update((state) => ({ ...state, [key]: value }));
    this.validation.update((state) => ({ ...state, [key]: '' }));
  }
}
