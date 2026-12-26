import {
  CostGuardConfig,
  isEmulatorEnvironment,
  isSafeDemoProjectId
} from "../config/costGuardConfig";
import {
  DisabledLiveGeminiProvider,
  MockGeminiProvider,
  ServerAiProvider
} from "./aiProvider";
import { FetchLike, LiveGeminiProvider } from "./liveGeminiProvider";

export type ServerProviderMode = "DISABLED" | "MOCK_EMULATOR" | "LIVE_GEMINI_ENABLED";

export interface ProviderFactoryInput {
  readonly config: CostGuardConfig;
  readonly projectId: string | undefined;
  readonly isEmulator?: boolean;
  readonly liveGeminiEnvFlag?: string;
  readonly hasConfiguredSecret?: boolean;
  readonly apiKeyProvider?: () => string | undefined;
  readonly fetchFn?: FetchLike;
}

/**
 * Üretim güvenliği garantili sağlayıcı fabrikası (GATE 10).
 *
 * Kurallar:
 * 1. Yerel demo emülatöründe (demo-*) yalnızca MockGeminiProvider döner; asla canlı Gemini'ye çıkmaz.
 * 2. Üretimde canlı sağlayıcı varsayılan KAPALIDIR (DisabledLiveGeminiProvider).
 * 3. Yalnızca ANLA_ENABLE_LIVE_GEMINI="true" VE Secret Manager anahtarı mevcutsa LiveGeminiProvider döner.
 *    (Bu durumda dahi Firestore systemConfig/aiControl fail-closed + App Check + Auth + Kota + Privacy Shield zorunludur.)
 */
export function resolveServerProviderMode(input: ProviderFactoryInput): ServerProviderMode {
  const emulator = input.isEmulator ?? isEmulatorEnvironment();
  if (emulator && isSafeDemoProjectId(input.projectId)) {
    return "MOCK_EMULATOR";
  }

  const explicitLiveFlag = input.liveGeminiEnvFlag === "true";
  const secretPresent =
    input.hasConfiguredSecret === true ||
    Boolean(input.apiKeyProvider?.()?.trim());

  if (explicitLiveFlag && secretPresent) {
    return "LIVE_GEMINI_ENABLED";
  }

  return "DISABLED";
}

export function createSafeServerProvider(input: ProviderFactoryInput): ServerAiProvider {
  const mode = resolveServerProviderMode(input);
  switch (mode) {
    case "MOCK_EMULATOR":
      return new MockGeminiProvider("SUCCESS");
    case "LIVE_GEMINI_ENABLED":
      return new LiveGeminiProvider(
        input.config,
        input.apiKeyProvider ?? (() => process.env.GEMINI_API_KEY),
        input.fetchFn
      );
    case "DISABLED":
      return new DisabledLiveGeminiProvider(input.config);
  }
}
