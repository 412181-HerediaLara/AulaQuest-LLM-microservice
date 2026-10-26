/** Must stay aligned with application-local-demo.yml defaults. */
export const LOCAL_DEMO_BREAKER = {
  openWaitSeconds: 5,
  recoverySafetyMarginMs: 400,
  maxRecoveryProbeAttempts: 3,
  recoveryProbeRetryDelayMs: 350,
} as const;
