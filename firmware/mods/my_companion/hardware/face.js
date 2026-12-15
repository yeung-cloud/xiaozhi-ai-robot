import { Emotion } from 'face-state'

const emotions = Object.freeze({
  neutral: Emotion.NEUTRAL,
  listening: Emotion.NEUTRAL,
  thinking: Emotion.DOUBTFUL,
  speaking: Emotion.HAPPY,
  happy: Emotion.HAPPY,
  sad: Emotion.SAD,
  angry: Emotion.ANGRY,
  caring: Emotion.HAPPY,
  excited: Emotion.HAPPY,
  surprised: Emotion.DOUBTFUL,
})

export class FaceController {
  constructor(face, logger) {
    this.face = face
    this.logger = logger
  }

  configure({ preset, colors }) {
    for (const key of ['primary', 'secondary']) {
      const rgb = Number.parseInt(colors[key].slice(1), 16)
      this.face.setColor(key, rgb >> 16, (rgb >> 8) & 255, rgb & 255)
    }
    this.idleEmotion = Emotion[preset]
    this.face.setEmotion(this.idleEmotion)
  }

  apply(emotion) {
    try {
      const native = Object.hasOwn(emotions, emotion) ? emotions[emotion] : Emotion.NEUTRAL
      this.face.setEmotion(emotion === 'neutral' ? (this.idleEmotion ?? native) : native)
      this.logger.debug(`${emotion} native=${native}`)
    } catch (error) {
      this.logger.error(String(error))
    }
  }
}
