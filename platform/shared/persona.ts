export type Definition = {
  persona: { name: string; language: string; prompt: string; greeting: string }
  voice: { provider: string; voiceId: string }
}
export type Template = Definition & { id: number; system: boolean }
export function copyRole(source?: Definition): Definition {
  return {
    persona: source ? { ...source.persona } : {name: '', prompt: '', language: 'zh-CN', greeting: ''},
    voice: source ? { ...source.voice } : {provider: 'apiyi', voiceId: ''},
  }
}
