// The provider may finish ASR after response.done. Keep only bounded text, never PCM.
export class TurnHistory {
  pending = new Set()
  writes = 0

  constructor(write, failed) {
    this.write = write
    this.failed = failed
  }

  begin(itemId) {
    this.active = { itemId, at: new Date(), user: '', assistant: '' }
  }

  transcript({ itemId, text, delta }) {
    const turn = itemId
      ? [this.active, ...this.pending].find((t) => t?.itemId === itemId)
      : (this.active ?? [...this.pending].at(-1))
    if (!turn) return
    if (typeof text === 'string') {
      turn.user = text.slice(0, 16384)
      turn.final = true
      if (turn.timer) this.flush(turn)
    } else if (!turn.final && typeof delta === 'string') turn.user = (turn.user + delta).slice(0, 16384)
  }

  reply(delta) {
    if (this.active) this.active.assistant = (this.active.assistant + delta).slice(0, 16384)
  }

  finish() {
    const turn = this.active
    this.active = undefined
    if (!turn) return
    turn.end = new Date()
    if (turn.final) return this.flush(turn)
    if (this.pending.size >= 4) this.flush(this.pending.values().next().value)
    this.pending.add(turn)
    turn.timer = setTimeout(() => this.flush(turn), 1500)
  }

  flush(turn) {
    clearTimeout(turn.timer)
    this.pending.delete(turn)
    const messages = [
      { role: 'USER', content: turn.user.toWellFormed(), at: turn.at },
      { role: 'ASSISTANT', content: turn.assistant.toWellFormed(), at: turn.end },
    ].filter((m) => m.content.trim())
    if (!messages.length) return
    if (this.writes >= 4) return this.failed()
    this.writes++
    Promise.resolve()
      .then(() => this.write(messages))
      .catch(this.failed)
      .finally(() => this.writes--)
  }

  close() {
    this.active = undefined
    for (const turn of this.pending) this.flush(turn)
  }
}
