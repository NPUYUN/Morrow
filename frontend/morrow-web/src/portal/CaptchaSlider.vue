<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { DArrowRight } from '@element-plus/icons-vue'
import { authApi, type CaptchaChallenge } from '../api/auth'
import { errorMessage } from '../api/client'

const props = defineProps<{ cancellable?: boolean }>()
const emit = defineEmits<{ verified: [proof: string, expiresAt: string]; cancel: [] }>()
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
const track = ref<HTMLElement>()
const trackWidth = ref(330)
const backgroundReady = ref(false)
const pieceReady = ref(false)

let mounted = true
let challengeRevision = 0
let activePointer: number | undefined
let captureTarget: HTMLElement | undefined
let resizeObserver: ResizeObserver | undefined
const handleSize = 44
const maxPosition = computed(() => Math.max(0, trackWidth.value - handleSize))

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
  cancelDrag()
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
  if (activePointer !== undefined || event.button !== 0 || !canMove()) return
  activePointer = event.pointerId
  captureTarget = event.currentTarget as HTMLElement
  dragging.value = true
  dragStart.value = event.clientX
  positionStart.value = position.value
  captureTarget.setPointerCapture(event.pointerId)
}

function pointerMove(event: PointerEvent) {
  if (!dragging.value || activePointer !== event.pointerId) return
  position.value = Math.max(
    0,
    Math.min(maxPosition.value, positionStart.value + event.clientX - dragStart.value),
  )
}

function cancelDrag() {
  const pointer = activePointer
  const target = captureTarget
  activePointer = undefined
  captureTarget = undefined
  dragging.value = false
  if (pointer !== undefined && target?.hasPointerCapture(pointer))
    target.releasePointerCapture(pointer)
}

function cancelPointer(event: PointerEvent) {
  if (activePointer === event.pointerId) cancelDrag()
}

function canMove() {
  return !!challenge.value && !busy.value && !proofReady.value && imagesReady() && !!slider.value
}

function pointerUp(event: PointerEvent) {
  if (activePointer !== event.pointerId || !dragging.value) return
  cancelDrag()
  void verify()
}

function keyDown(event: KeyboardEvent) {
  if (!canMove() || activePointer !== undefined) return
  const step = event.shiftKey ? 10 : 1
  const moves: Record<string, number> = {
    ArrowLeft: position.value - step,
    ArrowRight: position.value + step,
    Home: 0,
    End: maxPosition.value,
  }
  if (event.key in moves) {
    event.preventDefault()
    position.value = Math.max(0, Math.min(maxPosition.value, moves[event.key]!))
  } else if (event.key === 'Enter' || event.key === ' ') {
    event.preventDefault()
    void verify()
  }
}

async function verify() {
  if (!canMove()) return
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
    notice.value = '验证通过。'
    emit('verified', result.captchaVerification, result.expiresAt)
  } catch (error) {
    if (!mounted || revision !== challengeRevision) return
    const message = errorMessage(error)
    await load()
    if (mounted && revision + 1 === challengeRevision && challenge.value)
      notice.value = `${message} 已更换拼图，请重试。`
  } finally {
    if (mounted && revision === challengeRevision) busy.value = false
  }
}

watch(track, (element) => {
  resizeObserver?.disconnect()
  if (!element) return
  const resize = () => {
    cancelDrag()
    trackWidth.value = element.clientWidth
    position.value = Math.min(position.value, maxPosition.value)
  }
  resize()
  resizeObserver = new ResizeObserver(resize)
  resizeObserver.observe(element)
})
onMounted(() => {
  window.addEventListener('blur', cancelDrag)
  void load()
})
onBeforeUnmount(() => {
  mounted = false
  challengeRevision++
  cancelDrag()
  resizeObserver?.disconnect()
  window.removeEventListener('blur', cancelDrag)
})
</script>

<template>
  <section class="captcha-box" aria-label="图形验证">
    <header>
      <strong>完成拼图验证</strong>
      <div class="captcha-controls">
        <button type="button" :disabled="busy" @click="load">刷新</button>
        <button v-if="props.cancellable" type="button" @click="emit('cancel')">取消</button>
      </div>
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
      ref="track"
      class="captcha-track"
      @pointermove="pointerMove"
      @pointerup="pointerUp"
      @pointercancel="cancelPointer"
      @lostpointercapture="cancelPointer"
    >
      <span class="captcha-progress" :style="{ width: `${position + handleSize}px` }" />
      <button
        type="button"
        role="slider"
        class="captcha-handle"
        :class="{ dragging }"
        :style="{ transform: `translateX(${position}px)` }"
        :disabled="busy || proofReady || !imagesReady()"
        aria-label="拼图位置"
        :aria-valuemin="0"
        :aria-valuemax="Math.round(maxPosition)"
        :aria-valuenow="Math.round(position)"
        aria-describedby="captcha-instructions"
        @pointerdown.prevent="pointerDown"
        @keydown="keyDown"
      >
        <DArrowRight aria-hidden="true" />
      </button>
      <span v-if="!proofReady" class="captcha-hint">向右拖动拼图块</span>
    </div>
    <p v-if="challenge" id="captcha-instructions">拖动拼图，或用方向键移动、回车验证。</p>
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
.captcha-controls {
  display: flex;
  gap: 12px;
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
  height: 46px;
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
  width: 44px;
  height: 44px;
  display: grid;
  place-items: center;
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
.captcha-handle svg {
  width: 18px;
  height: 18px;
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
