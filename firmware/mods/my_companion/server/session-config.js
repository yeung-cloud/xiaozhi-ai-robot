import { validatePush } from '../ai/realtime-protocol.js'

// The authenticated record stays intact for credential refresh. Never pass client persona hints.
export function providerIdentity(identity, snapshot) {
  if (snapshot?.status !== 'BOUND') return identity
  const { persona, voice } = snapshot.config
  if (
    typeof persona?.name !== 'string' ||
    typeof persona.prompt !== 'string' ||
    typeof persona.greeting !== 'string' ||
    !['zh-CN', 'en-US', 'ja-JP'].includes(persona.language) ||
    voice?.provider !== 'apiyi' ||
    typeof voice.voiceId !== 'string' ||
    (voice.voiceId && !/^[A-Za-z][A-Za-z0-9_-]{0,63}$/.test(voice.voiceId))
  )
    throw new Error('INVALID_PLATFORM_CONFIG')
  const instructions = [
    `你的名字是${persona.name}。使用 ${persona.language} 回复。`,
    persona.prompt,
    persona.greeting && `开场问候：${persona.greeting}`,
  ]
    .filter(Boolean)
    .join('\n')
  if (instructions.length > 8192) throw new Error('INVALID_PLATFORM_CONFIG')
  return { ...identity, instructions, voiceId: voice.voiceId || identity.voiceId }
}

export function configPush(sessionId, snapshot, maxBytes) {
  const { audio, face } = snapshot.config
  const event = {
    type: 'device.config.push',
    sessionId,
    version: snapshot.version,
    config: {
      audio: { volume: audio.volume },
      face: { preset: face.preset, colors: { primary: face.colors.primary, secondary: face.colors.secondary } },
    },
  }
  validatePush(event)
  if (Buffer.byteLength(JSON.stringify(event)) >= maxBytes) throw new Error('MESSAGE_TOO_LARGE')
  return event
}
