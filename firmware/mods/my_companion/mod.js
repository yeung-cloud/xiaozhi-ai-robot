import { createAudioRuntime } from 'my-companion/audio-runtime'
import { Companion } from 'my-companion/companion'
import config from 'my-companion/config'
import { DeviceBootstrap } from 'my-companion/device-bootstrap'
import { openDeviceChannel } from 'my-companion/device-channel'
import { DeviceIdentity } from 'my-companion/device-identity'
import { deviceStore } from 'my-companion/device-store'
import { DeviceVoice } from 'my-companion/device-voice'
import { diagnosticSnapshot } from 'my-companion/diagnostics'
import httpRuntime from 'my-companion/http-runtime'
import { createLogger } from 'my-companion/logger'
import networkRuntime from 'my-companion/network-runtime'
import { Pairing } from 'my-companion/pairing'
import { pairingView } from 'my-companion/pairing-view'
import { RealtimePresentation } from 'my-companion/realtime-presentation'
import { createRealtimeRuntime } from 'my-companion/realtime-runtime'
import { createTimeRuntime } from 'my-companion/time-runtime'
import { TrustedTime } from 'my-companion/trusted-time'
import Preference from 'preference'

const store = deviceStore(Preference)
let pairing
let companion
let voice
let identity
let trustedTime
let bootstrap

// Local trusted provisioning adapter only; never called from server messages.
function install(record) {
  identity.provision(record.credentials, { confirmed: true })
  identity.persisted = true
  voice.options = { ...config.realtime, url: record.url, deviceId: record.credentials.deviceId }
}

// Supply fresh authenticated time evidence and a nonce source locally after every boot.
// Neither the verifier nor an assertion of trust can be restored from Preference.
export function configureDeviceRuntime({ verifyEvidence, proof, nonce }) {
  if (!identity || identity.disposed || typeof verifyEvidence !== 'function' || typeof nonce !== 'function')
    return false
  trustedTime.verifyEvidence = verifyEvidence
  if (!trustedTime.acceptEvidence(proof)) return false
  identity.nonce = nonce
  if (identity.getDiagnostics().configured && !voice.session && !bootstrap.pending) pairing.start(true)
  return true
}
export function configureDevice(value, { confirmed = false, nonce = undefined } = {}) {
  if (!identity || !voice) return { ok: false, code: 'NOT_INITIALIZED' }
  if (confirmed !== true) return { ok: false, code: 'EXPLICIT_PROVISION_REQUIRED' }
  if (identity.disposed) return { ok: false, code: 'DISPOSED' }
  try {
    install(store.save(value))
    if (nonce) identity.nonce = nonce
    pairing.start(true)
    return { ok: true }
  } catch (error) {
    return {
      ok: false,
      code:
        error instanceof Error && ['INVALID_ENDPOINT', 'STORAGE_FAILED'].includes(error.message)
          ? error.message
          : 'INVALID_CREDENTIALS',
    }
  }
}

export async function onContextCreated(robot) {
  voice?.dispose()
  if (companion) await companion.close()
  companion = new Companion(robot, config, { httpRuntime, networkRuntime })
  const timeRuntime = createTimeRuntime(config.bootstrap.timeHost)
  trustedTime = new TrustedTime({ runtime: timeRuntime, wifi: companion.wifi, timeoutMs: config.bootstrap.timeoutMs })
  identity = new DeviceIdentity({ isTimeTrusted: () => trustedTime.isTrusted() })
  const runtime = createRealtimeRuntime({
    isTimeTrusted: () => trustedTime.isTrusted(),
    deviceCredentials: () => identity.connectionCredentials(),
  })
  bootstrap = new DeviceBootstrap({
    identity,
    wifi: companion.wifi,
    time: trustedTime,
    timer: timeRuntime.timer,
    timeoutMs: config.bootstrap.timeoutMs,
    openChannel: () => openDeviceChannel({ runtime, url: voice.options.url, limits: voice.options }),
  })
  const logger = createLogger('realtime', config.debug.enabled)
  let volume
  function onConfig(settings) {
    volume = settings.audio.volume
    voice.session?.output.setVolume(volume)
    companion.face.configure(settings.face)
  }
  function clearSettings() {
    volume = undefined
    try {
      companion.face.configure({ preset: 'NEUTRAL', colors: { primary: '#ffffff', secondary: '#000000' } })
    } catch {
      logger.error('PRESENTATION_ERROR')
    }
  }
  const presentation = new RealtimePresentation(companion, logger)
  voice = new DeviceVoice({
    options: config.realtime,
    runtime,
    wifi: companion.wifi,
    createAudio(options) {
      const audio = createAudioRuntime(robot, options)
      if (volume !== undefined) audio.output.setVolume(volume)
      return audio
    },
    // No authenticated time verifier, duplex proof or host-wide audio lease is installed.
    readiness: () => ({ timeTrusted: trustedTime.isTrusted() }),
    logger,
    acquire() {
      if (companion.apiTest) throw new Error('BUSY')
      let release
      const lease = new Promise((resolve) => {
        release = resolve
      })
      companion.runTask(() => lease)
      return release
    },
    callbacks: {
      onConfig,
      onPairing(event) {
        if (event.status === 'UNBOUND' || event.status === 'DISABLED') {
          voice.stop()
          clearSettings()
          if (event.status === 'UNBOUND') pairing.start(true)
          else {
            pairing.enter()
            pairing.result(event)
          }
        }
      },
      onPhase: (phase) =>
        companion.state.transition(['IDLE', 'LISTENING', 'THINKING', 'SPEAKING'].includes(phase) ? phase : 'LISTENING'),
      onEmotion: (emotion) => presentation.emotion(emotion),
      onAction: (action) => presentation.action(action),
    },
  })
  pairing = new Pairing({
    wifi: companion.wifi,
    timer: runtime.timer,
    open: (onResult) =>
      openDeviceChannel({ runtime, url: voice.options.url, limits: voice.options, pairing: { onResult, onConfig } }),
    render: pairingView(robot.ui.application, {
      confirm: () => pairing.confirmReset(),
      close: () => pairing.dismiss(),
      refresh: () => pairing.refresh(),
    }),
    reset() {
      identity.clear()
      clearSettings()
      identity.persisted = false
      identity.nonce = undefined
      voice.options = config.realtime
      return store.clear()
    },
  })
  const ownedPairing = pairing
  const unsubscribeIdentity = identity.onChange(() => voice.stop())
  const close = companion.close.bind(companion)
  const ownedVoice = voice
  const ownedBootstrap = bootstrap
  const ownedIdentity = identity
  const ownedTime = trustedTime
  companion.close = async () => {
    ownedPairing.dispose()
    ownedBootstrap.dispose()
    unsubscribeIdentity()
    ownedVoice.dispose()
    ownedIdentity.dispose()
    ownedTime.dispose()
    await close()
  }
  companion.start()
  const saved = store.load()
  if (saved) install(saved)
  pairing.start(!!saved)
  companion.addControl('pair', 'Pair device', () => {
    if (voice.session || bootstrap.pending) return logger.error('BUSY')
    pairing.enter()
  })
  companion.addControl('reset', 'Factory reset (local only)', () => pairing.askReset())
  companion.addControl('diagnostics', 'Companion: diagnostics (read only)', () => {
    const result = diagnosticSnapshot({
      robot,
      companion,
      voice,
      realtime: voice.session,
      transport: runtime,
      modLoaded: true,
      identity,
      time: trustedTime,
      bootstrap,
    })
    // Bound each log allocation; do not stringify one large report or any PCM.
    for (const check of result.checks) trace(`[Diagnostics] ${JSON.stringify(check)}\n`)
  })
  companion.addControl('bootstrap', 'Setup CHECK: network time + WSS config (no audio)', () => {
    if (voice.session || bootstrap.pending) return logger.error('BUSY')
    pairing.pause()
    void bootstrap.start().then((result) => {
      logger.debug(`bootstrap=${result.code}`)
      if (!ownedIdentity.disposed && !ownedIdentity.blocked && ownedPairing.state === 'PAUSED') {
        ownedPairing.start(ownedIdentity.getDiagnostics().configured)
      }
    })
  })
  companion.addControl('bootstrap-stop', 'Setup STOP: cancel checks', () => bootstrap.stop())
  companion.addControl('voice-start', 'Voice START: mic + upload + playback', () => {
    if (!config.realtime.enabled) {
      logger.error('REALTIME_DISABLED')
      return
    }
    if (bootstrap.pending || voice.session) return
    pairing.pause()
    const result = voice.start({ confirmed: true })
    if (!result.ok) {
      logger.error(result.code)
      pairing.start(identity.getDiagnostics().configured)
    }
  })
  companion.addControl('voice-stop', 'Voice STOP: release audio + WSS', () => {
    if (!voice.session) return
    voice.stop()
    pairing.start(identity.getDiagnostics().configured)
  })
  companion.addControl('voice-interrupt', 'Voice interrupt: stop playback', () => voice.interrupt())
}
