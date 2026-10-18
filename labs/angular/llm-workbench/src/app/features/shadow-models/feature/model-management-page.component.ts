import { ChangeDetectionStrategy, Component, computed, inject, OnInit, signal } from '@angular/core';
import {
  GenericBadge,
  GenericButton,
  GenericButtonStyle,
  GenericCallout,
  GenericCard,
  GenericTable,
  GenericTableCell,
  type GenericTableColumn,
  type GenericTableRow
} from '@2026-p4-fe/ui';

import { Router } from '@angular/router';

import { generateUuidV4 } from '../../../core/util/uuid';
import { ShadowModelsStore } from '../data-access/shadow-models.store';
import { CalibrationTargetSelectorComponent } from '../ui/calibration-target-selector.component';
import { FunctionAssignmentsPanelComponent } from '../ui/function-assignments-panel.component';
import { RegisterCredentialDialogComponent } from '../ui/register-credential-dialog.component';

@Component({
  selector: 'wb-model-management-page',
  standalone: true,
  imports: [
    CalibrationTargetSelectorComponent,
    FunctionAssignmentsPanelComponent,
    RegisterCredentialDialogComponent,
    GenericBadge,
    GenericButton,
    GenericButtonStyle,
    GenericCallout,
    GenericCard,
    GenericTable,
    GenericTableCell
  ],
  templateUrl: './model-management-page.component.html',
  styleUrl: './model-management-page.component.css',
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ModelManagementPageComponent implements OnInit {
  private readonly router = inject(Router);
  readonly store = inject(ShadowModelsStore);

  readonly models = this.store.models;
  readonly target = this.store.calibrationTarget;
  readonly evaluatorAssignment = this.store.evaluatorAssignment;
  readonly tutorAssignment = this.store.tutorAssignment;
  readonly loading = this.store.loading;
  readonly error = this.store.error;

  readonly showRegisterDialog = signal(false);
  readonly credentialNotice = signal<string | null>(null);

  readonly modelColumns: GenericTableColumn[] = [
    { key: 'provider', header: 'Proveedor' },
    { key: 'modelId', header: 'Modelo ID' },
    { key: 'credential', header: 'Credencial' },
    { key: 'evaluator', header: 'Rol Evaluador' },
    { key: 'target', header: 'Objetivo Calibración' }
  ];

  readonly modelRows = computed<GenericTableRow[]>(() =>
    this.models().map((model) => ({
      provider: model.providerKey,
      modelId: model.modelId,
      credential: model.credentialName || '-',
      evaluator: model.evaluatorState,
      target: model.calibrationTarget
    }))
  );

  ngOnInit(): void {
    void this.store.loadModels();
    void this.store.loadAssignments();
  }

  onSelectTarget(modelId: string): void {
    void this.store.selectTarget(modelId);
  }

  onSaveAssignment(event: { functionName: 'evaluator' | 'tutor'; deploymentId: string }): void {
    const idempotencyKey = generateUuidV4();
    void this.store.setAssignment(event.functionName, event.deploymentId, idempotencyKey);
  }

  openRegisterDialog(): void {
    this.showRegisterDialog.set(true);
  }

  closeRegisterDialog(event?: { credentialCreated?: boolean; credentialId?: string; providerKey?: string; displayName?: string } | void): void {
    this.showRegisterDialog.set(false);
    if (event && event.credentialCreated) {
      this.credentialNotice.set(
        `Nota: La credencial '${event.displayName || event.providerKey}' (ID: ${event.credentialId}) fue persistida en el backend, aunque no se completó la asignación de modelo.`
      );
    }
  }

  onCredentialCreated(event: { id: string; providerKey: string; displayName: string }): void {
    this.credentialNotice.set(
      `Credencial registrada con éxito para '${event.displayName || event.providerKey}' (ID: ${event.id}).`
    );
  }

  onModelRegistered(): void {
    this.showRegisterDialog.set(false);
    this.credentialNotice.set('Modelo y credencial registrados exitosamente.');
  }

  onNavigateToShadowRuns(): void {
    void this.router.navigate(['/models/shadow-runs']);
  }

  onNavigateToAdminCalibration(): void {
    void this.router.navigate(['/models/admin']);
  }
}
