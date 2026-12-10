export type AiMode = 'basic' | 'advanced';

export function simulateAiResponse(params: {
  prompt: string;
  mode: AiMode;
  customerName: string;
  simulateFailure?: boolean;
}): { reply: string; actualQuantity: number } {
  if (params.simulateFailure) {
    throw new Error('Simulated AI model inference timeout before completion');
  }

  const trimmed = params.prompt.trim();
  const modeLabel = params.mode === 'advanced' ? 'Advanced Reasoning Model' : 'Basic Assistant Model';

  const body =
    params.mode === 'advanced'
      ? `[${modeLabel}] Deep analysis for ${params.customerName}:\n` +
        `• Prompt evaluated: "${trimmed}"\n` +
        `• Architectural insight: Ensure idempotency keys stay constant across logical retries and authorize reservations before generating model tokens.\n` +
        `• Verification note: Usage has been reserved, verified, and committed atomically through @billing-engine/sdk.`
      : `[${modeLabel}] Hello ${params.customerName}! Regarding "${trimmed}": ` +
        `Your request was authorized against your active plan and metered via the Billing Engine SDK.`;

  return {
    reply: body,
    actualQuantity: 1,
  };
}
