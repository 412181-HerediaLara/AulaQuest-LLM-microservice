import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

import { WorkbenchContextStore } from '../../../core/context/workbench-context.store';
import { ShadowModelsApiService } from './shadow-models-api.service';
import type {
  CreateProviderCredentialRequest,
  DiscoveredModel,
  FunctionAssignment,
  ModelDeployment,
  ProviderCredentialSummary,
  ProviderDescriptor,
  ShadowRun,
  StartShadowRunRequest,
  TestModelResponse
} from '../models/shadow-models.models';

/** La administración de modelos exige rol de administrador de plataforma; con otra sesión el backend responde 403. */
export const ADMIN_REQUIRED_MESSAGE =
  'Tu sesión actual no tiene permiso para administrar modelos. Cambiá a «Admin de plataforma» en el selector de sesión del encabezado para ver y registrar modelos.';

@Injectable({ providedIn: 'root' })
export class ShadowModelsStore {
  private readonly api = inject(ShadowModelsApiService);
  private readonly context = inject(WorkbenchContextStore);

  private readonly modelsState = signal<readonly ModelDeployment[]>([]);
  private readonly providersState = signal<readonly ProviderDescriptor[]>([]);
  private readonly calibrationTargetState = signal<ModelDeployment | null>(null);
  private readonly evaluatorAssignmentState = signal<FunctionAssignment | null>(null);
  private readonly tutorAssignmentState = signal<FunctionAssignment | null>(null);
  private readonly shadowRunsState = signal<readonly ShadowRun[]>([]);
  private readonly loadingState = signal<boolean>(false);
  private readonly errorState = signal<string | null>(null);

  readonly models = this.modelsState.asReadonly();
  readonly providers = this.providersState.asReadonly();
  readonly calibrationTarget = this.calibrationTargetState.asReadonly();
  readonly evaluatorAssignment = this.evaluatorAssignmentState.asReadonly();
  readonly tutorAssignment = this.tutorAssignmentState.asReadonly();
  readonly shadowRuns = this.shadowRunsState.asReadonly();
  readonly loading = this.loadingState.asReadonly();
  readonly error = this.errorState.asReadonly();

  readonly candidateModels = computed(() =>
    this.modelsState().filter((m) => m.evaluatorState === 'CANDIDATE')
  );

  async loadModels(): Promise<void> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const models = await firstValueFrom(this.api.listEvaluatorModels());
      this.modelsState.set(models);
      const target = await firstValueFrom(this.api.getCalibrationTarget());
      this.calibrationTargetState.set(target);
    } catch (err: unknown) {
      this.modelsState.set([]);
      this.errorState.set(
        (err as { status?: number }).status === 403
          ? ADMIN_REQUIRED_MESSAGE
          : ((err as { message?: string }).message ?? 'Error al cargar modelos')
      );
    } finally {
      this.loadingState.set(false);
    }
  }

  async selectTarget(id: string): Promise<void> {
    this.loadingState.set(true);
    try {
      const selected = await firstValueFrom(this.api.selectCalibrationTarget(id));
      this.calibrationTargetState.set(selected);
      await this.loadModels();
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadAssignments(): Promise<void> {
    try {
      const ev = await firstValueFrom(this.api.getFunctionAssignment('evaluator'));
      this.evaluatorAssignmentState.set(ev);
    } catch {
      this.evaluatorAssignmentState.set(null);
    }

    try {
      const tu = await firstValueFrom(this.api.getFunctionAssignment('tutor'));
      this.tutorAssignmentState.set(tu);
    } catch {
      this.tutorAssignmentState.set(null);
    }
  }

  async setAssignment(functionName: 'evaluator' | 'tutor', deploymentId: string, idempotencyKey: string): Promise<void> {
    this.loadingState.set(true);
    try {
      const res = await firstValueFrom(this.api.setFunctionAssignment(functionName, deploymentId, idempotencyKey));
      if (functionName === 'evaluator') {
        this.evaluatorAssignmentState.set(res);
      } else {
        this.tutorAssignmentState.set(res);
      }
    } finally {
      this.loadingState.set(false);
    }
  }

  async loadShadowRuns(): Promise<void> {
    this.loadingState.set(true);
    try {
      const runs = await firstValueFrom(this.api.listShadowRuns(this.context.courseId()));
      this.shadowRunsState.set(runs);
    } catch {
      this.shadowRunsState.set([]);
    } finally {
      this.loadingState.set(false);
    }
  }

  async startShadowRun(request: StartShadowRunRequest): Promise<ShadowRun> {
    this.loadingState.set(true);
    try {
      const created = await firstValueFrom(this.api.startShadowRun(this.context.courseId(), request));
      await this.loadShadowRuns();
      return created;
    } finally {
      this.loadingState.set(false);
    }
  }

  /** Catálogo de proveedores instalados, con sus campos de credencial reales. */
  async loadProviders(): Promise<void> {
    try {
      const providers = await firstValueFrom(this.api.listProviders());
      this.providersState.set(providers);
    } catch {
      this.providersState.set([]);
    }
  }

  /** Alta de credencial (paso 1 del registro). No crea deployment todavía. */
  async createCredential(
    request: CreateProviderCredentialRequest
  ): Promise<ProviderCredentialSummary> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      return await firstValueFrom(this.api.createProviderCredential(request));
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al registrar la credencial');
      throw err;
    } finally {
      this.loadingState.set(false);
    }
  }

  /** Modelos reales disponibles para una credencial ya creada (paso 2). */
  async discoverModelsFor(credentialId: string): Promise<readonly DiscoveredModel[]> {
    try {
      return await firstValueFrom(this.api.discoverModels(credentialId));
    } catch {
      // El proveedor puede no soportar discovery (capabilities.modelDiscovery === false);
      // la UI debe permitir ingresar el modelId a mano en ese caso.
      return [];
    }
  }

  /** Prueba la conexión con un modelo; propaga el error para que la UI lo muestre. */
  async testModel(credentialId: string, modelId: string): Promise<TestModelResponse> {
    return firstValueFrom(this.api.testModel(credentialId, modelId));
  }

  /** Fija el deployment sobre una credencial ya creada (paso 3, cierra el alta). */
  async createDeployment(credentialId: string, modelId: string, slot = 1): Promise<ModelDeployment> {
    this.loadingState.set(true);
    this.errorState.set(null);
    try {
      const deployment = await firstValueFrom(
        this.api.createModelDeployment(credentialId, { modelId, slot })
      );
      await this.loadModels();
      return deployment;
    } catch (err: unknown) {
      this.errorState.set((err as { message?: string }).message ?? 'Error al registrar el modelo');
      throw err;
    } finally {
      this.loadingState.set(false);
    }
  }
}
