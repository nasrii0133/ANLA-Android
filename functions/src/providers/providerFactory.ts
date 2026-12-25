import {
  CostGuardConfig,
  isEmulatorEnvironment,
  isSafeDemoProjectId
} from "../config/costGuardConfig";
import { GatewayError } from "../errors/gatewayErrors";
import {
  DisabledLiveGeminiProvider,
  MockGeminiProvider,
  ServerAiProvider
} from "./aiProvider";

export type ServerProviderMode = "DISABLED" | "MOCK_EMULATOR" | "LIVE_GEMINI_PENDING_APPROVAL";

export interface ProviderFactoryInput {
  readonly config: CostGuardConfig;
  readonly projectId: string | undefined;
  readonly isEmulator?: boolean;
  readonly liveGeminiEnvFlag?: string;
  readonly hasConfiguredSecret?: boolean;
}

/**
 * Üretim güvenliği garantili sağlayıcı fabrikası (Faz 5.5).
 *
 * Kurallar:
 * 1. Yerel demo emülatöründe (demo-*) yalnızca MockGeminiProvider döner; asla canlı Gemini'ye çıkmaz.
 * 2. Üretimde canlı sağlayıcı varsayılan KAPALIDIR (DisabledLiveGeminiProvider).
 * 3. Secret eksikse veya açık onay bayrağı kapalıysa fail-closed davranır.
 */
export function resolveServerProviderMode(input: ProviderFactoryInput): ServerProviderMode {
  const emulator = input.isEmulator ?? isEmulatorEnvironment();
  if (emulator && isSafeDemoProjectId(input.projectId)) {
    return "MOCK_EMULATOR";
  }

  // Faz 5.5 güvenlik kilidi: Canlı Gemini yalnızca Faz 5.6 kullanıcı onayı + secret sonrası açılır.
  const explicitLiveFlag = input.liveGeminiEnvFlag === "true";
  if (explicitLiveFlag && input.hasConfiguredSecret) {
    return "LIVE_GEMINI_PENDING_APPROVAL";
  }

  return "DISABLED";
}

export function createSafeServerProvider(input: ProviderFactoryInput): ServerAiProvider {
  const mode = resolveServerProviderMode(input);
  switch (mode) {
    case "MOCK_EMULATOR":
      return new MockGeminiProvider("SUCCESS");
    case "LIVE_GEMINI_PENDING_APPROVAL":
      return new PendingApprovalLiveProvider(input.config);
    case "DISABLED":
      return new DisabledLiveGeminiProvider(input.config);
  }
}

class PendingApprovalLiveProvider implements ServerAiProvider {
  public readonly providerName = "LIVE_GEMINI_AWAITING_PHASE_5_6_APPROVAL";

  constructor(private readonly config: CostGuardConfig) {}

  async generateStructured(): Promise<never> {
    throw new GatewayError({
      code: "KILL_SWITCH_ACTIVE",
      userMessage: `Canlı Gemini bağlantısı (${this.config.economicModel}) Faz 5.5'te kilitlidir; kullanıcı Blaze ve canlı çağrı onayı sonrası Faz 5.6'da etkinleştirilecektir.`
    });
  }
}
