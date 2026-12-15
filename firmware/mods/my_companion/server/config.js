import { PlatformDeviceRegistry } from './device-registry.js'
import { ApiYiRealtimeProvider } from './providers/apiyi/apiyi-realtime-provider.js'
import { configFromEnvironment, modelConfig } from './providers/apiyi/model-config.js'

export function createProviderFactory(env = process.env) {
  if ((env.AI_REALTIME_PROVIDER ?? 'apiyi') !== 'apiyi') throw new Error('UNSUPPORTED_PROVIDER')
  const base = configFromEnvironment(env)
  return (device, onMetrics) =>
    new ApiYiRealtimeProvider({
      env,
      onMetrics,
      config: modelConfig(base.model, {
        ...base,
        instructions: device.instructions || base.instructions,
        voice: device.voiceId ?? base.voice,
      }),
    })
}

export function serverEnvironment(env = process.env) {
  const mode = env.DEVICE_REGISTRY_MODE ?? 'env'
  let devices
  let registry
  if (mode === 'platform') {
    registry = new PlatformDeviceRegistry({ baseUrl: env.PLATFORM_BASE_URL, token: env.PLATFORM_INTERNAL_TOKEN })
  } else if (mode !== 'env') throw new Error('INVALID_REGISTRY_MODE')
  else
    try {
      devices = JSON.parse(env.DEVICE_CREDENTIALS_JSON ?? 'null')
    } catch {
      throw new Error('INVALID_DEVICE_CONFIG')
    }
  return {
    devices,
    registry,
    host: env.AI_SERVER_HOST ?? '127.0.0.1',
    port: Number(env.AI_SERVER_PORT ?? 8787),
    providerFactory: createProviderFactory(env),
  }
}
