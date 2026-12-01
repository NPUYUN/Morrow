<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { authApi, type CaptchaChallenge } from '../api/auth'
import { errorMessage } from '../api/client'

const emit = defineEmits<{ verified: [proof: string] }>()
const challenge = ref<CaptchaChallenge>()
const busy = ref(false)
const notice = ref('')
const position = ref(0)
const dragStart = ref(0)
const positionStart = ref(0)
const dragging = ref(false)
const proofReady = ref(false)
const puzzle = ref<HTMLImageElement>()
const piece = ref<HTMLImageElement>()
const slider = ref<HTMLElement>()
const backgroundReady = ref(false)
const pieceReady = ref(false)

let mounted = true
let challengeRevision = 0

const imagesReady = () => backgroundReady.value && pieceReady.value

function pieceStyle() {
  const stage = slider.value
  const background = puzzle.value
  const cutout = piece.value
  if (
    !stage ||
    !background?.naturalWidth ||
    !background.naturalHeight ||
    !cutout?.naturalWidth ||
    !cutout.naturalHeight
  ) {
    return { transform: `translateX(${position.value}px)` }
  }
  return {
    width: `${(cutout.naturalWidth / background.naturalWidth) * 100}%`,
    height: `${(cutout.naturalHeight / background.naturalHeight) * 100}%`,
    transform: `translateX(${position.value}px)`,
  }
}

async function load() {
  const revision = ++challengeRevision
  busy.value = true
  notice.value = ''
  challenge.value = undefined
  position.value = 0
  proofReady.value = false
  backgroundReady.value = false
  pieceReady.value = false
  try {
    const result = await authApi.getCaptcha(
      `web-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`,
    )
    if (mounted && revision === challengeRevision) challenge.value = result
  } catch (error) {
    if (mounted && revision === challengeRevision) notice.value = errorMessage(error)
  } finally {
    if (mounted && revision === challengeRevision) busy.value = false
  }
}

function pointerDown(event: PointerEvent) {
  if (!challenge.value || busy.value || proofReady.value || !imagesReady() || !slider.value) return
  dragging.value = true
  dragStart.value = event.clientX
  positionStart.value = position.value
  ;(event.currentTarget as HTMLElement).setPointerCapture(event.pointerId)
}

function pointerMove(event: PointerEvent) {
  if (!dragging.value || !slider.value) return
  const max = Math.max(0, slider.value.clientWidth - 42)
  position.value = Math.max(0, Math.min(max, positionStart.value + event.clientX - dragStart.value))
}

async function pointerUp() {
  if (!dragging.value) return
  dragging.value = false
  if (!challenge.value || !slider.value || !puzzle.value || !imagesReady()) return
  const revision = challengeRevision
  busy.value = true
  notice.value = '正在验证…'
  try {
    const scale = puzzle.value.naturalWidth / slider.value.clientWidth
    const result = await authApi.checkCaptcha(challenge.value.captchaToken, {
      x: Math.round(position.value * scale),
      y: 5,
    })
    if (!mounted || revision !== challengeRevision) return
    proofReady.value = true
    notice.value = '验证通过，正在申请短信…'
    emit('verified', result.captchaVerification)
  } catch (error) {
    if (!mounted || revision !== challengeRevision) return
    notice.value = `${errorMessage(error)} 请刷新后重试。`
    await load()
  } finally {
    if (mounted && revision === challengeRevision) busy.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => {
  mounted = false
  challengeRevision++
})
</script>

<template>
  <section class="captcha-box" aria-label="图形验证">
    <header>
      <strong>完成拼图验证</strong>
      <button type="button" :disabled="busy" @click="load">刷新</button>
    </header>
    <div v-if="challenge" ref="slider" class="captcha-stage">
      <img
        ref="puzzle"
        class="captcha-background"
        :src="challenge.backgroundUrl"
        alt="拼图背景"
        @load="backgroundReady = true"
        @error="notice = '挑战图片加载失败，请刷新后重试。'"
      />
      <img
        ref="piece"
        class="captcha-piece"
        :src="challenge.pieceUrl"
        alt="拼图块"
        :style="pieceStyle()"
        @load="pieceReady = true"
        @error="notice = '挑战图片加载失败，请刷新后重试。'"
      />
    </div>
    <div
      v-if="challenge"
      class="captcha-track"
      @pointermove="pointerMove"
      @pointerup="pointerUp"
      @pointercancel="pointerUp"
    >
      <span class="captcha-progress" :style="{ width: `${position + 42}px` }" />
      <button
        type="button"
        class="captcha-handle"
        :class="{ dragging }"
        :style="{ transform: `translateX(${position}px)` }"
        :disabled="busy || proofReady || !imagesReady()"
        aria-label="向右拖动拼图块"
        @pointerdown.prevent="pointerDown"
      >
        ↔
      </button>
      <span v-if="!proofReady" class="captcha-hint">向右拖动拼图块</span>
    </div>
    <p v-if="notice" role="status">{{ notice }}</p>
  </section>
</template>

<style scoped>
.captcha-box {
  display: grid;
  gap: 10px;
  padding: 14px;
  border: 1px solid #d9e0e7;
  border-radius: 10px;
  background: #fff;
}
.captcha-box header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.captcha-box header button {
  color: #8d3e28;
}
.captcha-stage {
  position: relative;
  width: min(100%, 330px);
  aspect-ratio: 2 / 1;
  overflow: hidden;
  border-radius: 6px;
  background: #eef1f4;
  touch-action: none;
}
.captcha-background {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: fill;
  user-select: none;
}
.captcha-piece {
  position: absolute;
  top: 0;
  left: 0;
  object-fit: fill;
  filter: drop-shadow(0 1px 2px #26374699);
  pointer-events: none;
  user-select: none;
}
.captcha-track {
  position: relative;
  width: min(100%, 330px);
  height: 42px;
  display: flex;
  align-items: center;
  border: 1px solid #d9e0e7;
  border-radius: 7px;
  background: #f3f5f7;
  overflow: hidden;
  touch-action: none;
}
.captcha-progress {
  position: absolute;
  inset: 0 auto 0 0;
  background: #fbe8df;
  pointer-events: none;
}
.captcha-handle {
  position: absolute;
  z-index: 1;
  left: 0;
  width: 42px;
  height: 40px;
  border-radius: 6px;
  background: #fff;
  border: 1px solid #cbd3db;
  cursor: grab;
  touch-action: none;
}
.captcha-handle.dragging {
  cursor: grabbing;
  background: #8d3e28;
  color: #fff;
}
.captcha-hint {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: #66717b;
  font-size: 13px;
  pointer-events: none;
}
.captcha-box p {
  margin: 0;
  color: #66717b;
  font-size: 13px;
}
</style>
