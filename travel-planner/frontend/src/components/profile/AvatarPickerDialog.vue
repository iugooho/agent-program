<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'

import type { UserResponse } from '@/api/schema'
import { uploadAvatar } from '@/api/users'
import {
  AVATAR_OUTPUT_SIZE,
  AVATAR_PRESETS,
  AVATAR_VIEWPORT,
  validateAvatarFile
} from '@/data/avatarPresets'

interface CropSource {
  url: string
  image: HTMLImageElement
  baseWidth: number
  baseHeight: number
  fileName: string
}

const props = defineProps<{
  open: boolean
  currentAvatarUrl?: string | null
  displayName?: string
}>()

const emit = defineEmits<{
  'update:open': [open: boolean]
  saved: [user: UserResponse]
}>()

const dialogRef = ref<HTMLElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const mode = ref<'preset' | 'upload'>('preset')
const selectedPresetId = ref<string | null>(null)
const saving = ref(false)
const error = ref('')
const dragging = ref(false)
const cropSource = shallowRef<CropSource | null>(null)
const crop = reactive({ zoomPercent: 100, offsetX: 0, offsetY: 0 })

let previousOverflow = ''
let dragOrigin: { x: number; y: number; offsetX: number; offsetY: number } | null = null

const selectedPreset = computed(() =>
  AVATAR_PRESETS.find((item) => item.id === selectedPresetId.value)
)

const previewImage = computed(() => {
  if (mode.value === 'preset') {
    return selectedPreset.value?.image ?? props.currentAvatarUrl ?? AVATAR_PRESETS[0].image
  }
  return ''
})

const showcaseTitle = computed(() => {
  if (mode.value === 'preset') {
    return selectedPreset.value?.name ?? '当前头像'
  }
  return cropSource.value ? '调整取景，让头像更有故事' : '从一张旅行照片开始'
})

const showcaseCaption = computed(() => {
  if (mode.value === 'preset') {
    return (
      selectedPreset.value?.caption ??
      (props.currentAvatarUrl ? '从右侧挑一个喜欢的新形象' : '挑一个代表你的旅行气质')
    )
  }
  return cropSource.value
    ? '拖动照片调整位置，滚轮或滑块缩放，圆框内就是最终效果。'
    : '支持 JPG、PNG，原图不超过 2MB；选定后可自由构图。'
})

const canSave = computed(() => {
  if (mode.value === 'preset') return Boolean(selectedPresetId.value)
  return Boolean(cropSource.value)
})

const cropImageStyle = computed(() => {
  const source = cropSource.value
  if (!source) return {}
  const zoom = crop.zoomPercent / 100
  const left = AVATAR_VIEWPORT / 2 + crop.offsetX - (source.baseWidth * zoom) / 2
  const top = AVATAR_VIEWPORT / 2 + crop.offsetY - (source.baseHeight * zoom) / 2
  return {
    width: `${source.baseWidth}px`,
    height: `${source.baseHeight}px`,
    transform: `translate3d(${left}px, ${top}px, 0) scale(${zoom})`
  }
})

watch(
  () => props.open,
  async (open) => {
    if (open) {
      previousOverflow = document.body.style.overflow
      document.body.style.overflow = 'hidden'
      resetPicker()
      await nextTick()
      dialogRef.value?.focus()
      return
    }
    document.body.style.overflow = previousOverflow
    revokeSource()
  },
  { immediate: true }
)

onBeforeUnmount(() => {
  document.body.style.overflow = previousOverflow
  revokeSource()
})

function resetPicker(): void {
  revokeSource()
  mode.value = 'preset'
  selectedPresetId.value = props.currentAvatarUrl ? null : AVATAR_PRESETS[0].id
  crop.zoomPercent = 100
  crop.offsetX = 0
  crop.offsetY = 0
  error.value = ''
  saving.value = false
}

function revokeSource(): void {
  if (cropSource.value) URL.revokeObjectURL(cropSource.value.url)
  cropSource.value = null
  dragOrigin = null
  dragging.value = false
}

function chooseMode(next: 'preset' | 'upload'): void {
  mode.value = next
  error.value = ''
  if (next === 'preset' && !selectedPresetId.value && !props.currentAvatarUrl) {
    selectedPresetId.value = AVATAR_PRESETS[0].id
  }
}

function choosePreset(id: string): void {
  selectedPresetId.value = id
  mode.value = 'preset'
  error.value = ''
}

function openFilePicker(): void {
  if (!saving.value) fileInput.value?.click()
}

async function handleFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  error.value = validateAvatarFile(file)
  if (error.value) return

  const objectUrl = URL.createObjectURL(file)
  try {
    const image = await loadImage(objectUrl)
    if (image.naturalWidth < 32 || image.naturalHeight < 32) {
      URL.revokeObjectURL(objectUrl)
      error.value = '头像图片尺寸不能小于 32×32'
      return
    }
    if (image.naturalWidth > 4096 || image.naturalHeight > 4096) {
      URL.revokeObjectURL(objectUrl)
      error.value = '头像图片尺寸不能超过 4096×4096'
      return
    }
    revokeSource()
    const baseScale = Math.max(
      AVATAR_VIEWPORT / image.naturalWidth,
      AVATAR_VIEWPORT / image.naturalHeight
    )
    cropSource.value = {
      url: objectUrl,
      image,
      baseWidth: image.naturalWidth * baseScale,
      baseHeight: image.naturalHeight * baseScale,
      fileName: file.name
    }
    crop.zoomPercent = 100
    crop.offsetX = 0
    crop.offsetY = 0
    mode.value = 'upload'
  } catch {
    URL.revokeObjectURL(objectUrl)
    error.value = '这张图片暂时无法读取，请换一张 JPG 或 PNG'
  }
}

function loadImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image()
    image.decoding = 'async'
    image.onload = () => resolve(image)
    image.onerror = () => reject(new Error('图片加载失败'))
    image.src = url
  })
}

function clampCrop(): void {
  const source = cropSource.value
  if (!source) return
  const zoom = crop.zoomPercent / 100
  const maxX = Math.max(0, (source.baseWidth * zoom - AVATAR_VIEWPORT) / 2)
  const maxY = Math.max(0, (source.baseHeight * zoom - AVATAR_VIEWPORT) / 2)
  crop.offsetX = Math.min(maxX, Math.max(-maxX, crop.offsetX))
  crop.offsetY = Math.min(maxY, Math.max(-maxY, crop.offsetY))
}

function adjustZoom(delta: number): void {
  crop.zoomPercent = Math.min(260, Math.max(100, crop.zoomPercent + delta))
  clampCrop()
}

function resetCrop(): void {
  crop.zoomPercent = 100
  crop.offsetX = 0
  crop.offsetY = 0
}

function startDrag(event: PointerEvent): void {
  if (!cropSource.value || saving.value || event.button !== 0) return
  dragOrigin = { x: event.clientX, y: event.clientY, offsetX: crop.offsetX, offsetY: crop.offsetY }
  dragging.value = true
  ;(event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId)
}

function moveDrag(event: PointerEvent): void {
  if (!dragOrigin) return
  crop.offsetX = dragOrigin.offsetX + event.clientX - dragOrigin.x
  crop.offsetY = dragOrigin.offsetY + event.clientY - dragOrigin.y
  clampCrop()
}

function endDrag(event: PointerEvent): void {
  if (!dragOrigin) return
  ;(event.currentTarget as HTMLElement).releasePointerCapture?.(event.pointerId)
  dragOrigin = null
  dragging.value = false
}

function onCropWheel(event: WheelEvent): void {
  adjustZoom(event.deltaY < 0 ? 8 : -8)
}

function onZoomInput(event: Event): void {
  crop.zoomPercent = Number((event.target as HTMLInputElement).value)
  clampCrop()
}

async function presetFile(): Promise<File> {
  const preset = selectedPreset.value
  if (!preset) throw new Error('先挑一个喜欢的预设头像')
  const response = await fetch(preset.image)
  if (!response.ok) throw new Error('头像素材加载失败，请稍后重试')
  const blob = await response.blob()
  return new File([blob], `tripstar-avatar-${preset.id}.png`, { type: 'image/png' })
}

function renderCrop(): Promise<Blob> {
  const source = cropSource.value
  if (!source) return Promise.reject(new Error('请先选择一张照片'))
  const canvas = document.createElement('canvas')
  canvas.width = AVATAR_OUTPUT_SIZE
  canvas.height = AVATAR_OUTPUT_SIZE
  const context = canvas.getContext('2d')
  if (!context) return Promise.reject(new Error('当前浏览器不支持头像裁剪'))
  context.fillStyle = '#071a20'
  context.fillRect(0, 0, AVATAR_OUTPUT_SIZE, AVATAR_OUTPUT_SIZE)
  context.imageSmoothingEnabled = true
  context.imageSmoothingQuality = 'high'
  const zoom = crop.zoomPercent / 100
  const scale = (source.baseWidth / source.image.naturalWidth) * zoom
  const cropSize = AVATAR_VIEWPORT / scale
  const sourceX = source.image.naturalWidth / 2 - (AVATAR_VIEWPORT / 2 + crop.offsetX) / scale
  const sourceY = source.image.naturalHeight / 2 - (AVATAR_VIEWPORT / 2 + crop.offsetY) / scale
  context.drawImage(
    source.image,
    sourceX,
    sourceY,
    cropSize,
    cropSize,
    0,
    0,
    AVATAR_OUTPUT_SIZE,
    AVATAR_OUTPUT_SIZE
  )
  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => (blob ? resolve(blob) : reject(new Error('头像导出失败，请换一张图片'))),
      'image/jpeg',
      0.92
    )
  })
}

async function saveAvatar(): Promise<void> {
  if (saving.value || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    let file: File
    if (mode.value === 'preset') {
      file = await presetFile()
    } else {
      const blob = await renderCrop()
      file = new File([blob], `tripstar-traveler-${Date.now()}.jpg`, { type: 'image/jpeg' })
    }
    const updated = await uploadAvatar(file)
    emit('saved', updated)
    emit('update:open', false)
  } catch (reason: unknown) {
    error.value = reason instanceof Error ? reason.message : '头像更新失败，请稍后重试'
  } finally {
    saving.value = false
  }
}

function close(): void {
  if (saving.value) return
  emit('update:open', false)
}

function onOverlay(event: MouseEvent): void {
  if (event.target === event.currentTarget) close()
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault()
    close()
  }
}
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="avatar-overlay" @mousedown.self="onOverlay" @keydown="onKeydown">
      <section
        ref="dialogRef"
        class="avatar-studio"
        role="dialog"
        aria-modal="true"
        aria-labelledby="avatar-studio-title"
        tabindex="-1"
      >
        <header class="avatar-studio__head">
          <div>
            <p><span aria-hidden="true">✦</span> AVATAR STUDIO <span aria-hidden="true">✦</span></p>
            <h2 id="avatar-studio-title">选择你的旅行头像</h2>
          </div>
          <button
            type="button"
            class="avatar-studio__close"
            aria-label="关闭头像选择"
            :disabled="saving"
            @click="close"
          >
            <svg
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              aria-hidden="true"
            >
              <path d="m6 6 12 12M18 6 6 18" stroke-linecap="round" />
            </svg>
          </button>
        </header>

        <div class="avatar-studio__body">
          <div class="avatar-showcase">
            <div class="avatar-showcase__ring" aria-live="polite">
              <div v-if="mode === 'preset'" class="avatar-showcase__image">
                <img :src="previewImage" alt="头像预览" />
              </div>
              <div v-else-if="cropSource" class="avatar-showcase__crop">
                <div class="crop-scene crop-scene--mini">
                  <img
                    :src="cropSource.url"
                    :style="cropImageStyle"
                    alt="头像裁剪预览"
                    draggable="false"
                  />
                </div>
              </div>
              <div v-else class="avatar-showcase__empty" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.35">
                  <path d="M4 8.5h3l1.4-2.2h7.2L17 8.5h3v9.2H4V8.5Z" stroke-linejoin="round" />
                  <circle cx="12" cy="13" r="3.2" />
                </svg>
              </div>
              <span class="avatar-showcase__shine" aria-hidden="true"></span>
            </div>
            <div class="avatar-showcase__copy">
              <small>YOUR TRAVEL IDENTITY</small>
              <strong>{{ showcaseTitle }}</strong>
              <span>{{ showcaseCaption }}</span>
            </div>
          </div>

          <div class="avatar-tabs" role="tablist" aria-label="头像来源">
            <button
              type="button"
              role="tab"
              :aria-selected="mode === 'preset'"
              :class="{ 'is-active': mode === 'preset' }"
              @click="chooseMode('preset')"
            >
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.55"
                aria-hidden="true"
              >
                <path
                  d="m12 3 2.1 5.4L20 10l-5.9 1.6L12 17l-2.1-5.4L4 10l5.9-1.6L12 3Z"
                  stroke-linejoin="round"
                />
              </svg>
              精选头像
              <span>{{ AVATAR_PRESETS.length }}</span>
            </button>
            <button
              type="button"
              role="tab"
              :aria-selected="mode === 'upload'"
              :class="{ 'is-active': mode === 'upload' }"
              @click="chooseMode('upload')"
            >
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.55"
                aria-hidden="true"
              >
                <path
                  d="M12 16V5m0 0L8 9m4-4 4 4M5 15v3.5h14V15"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
              上传照片
              <span>自由裁剪</span>
            </button>
          </div>

          <div
            v-if="mode === 'preset'"
            class="avatar-gallery"
            role="group"
            aria-label="精选旅行头像"
          >
            <button
              v-for="preset in AVATAR_PRESETS"
              :key="preset.id"
              type="button"
              class="avatar-choice"
              :class="{ 'is-selected': selectedPresetId === preset.id }"
              :style="{ '--choice-tone': preset.tone }"
              :aria-pressed="selectedPresetId === preset.id"
              :title="`${preset.name} · ${preset.caption}`"
              :disabled="saving"
              @click="choosePreset(preset.id)"
            >
              <span class="avatar-choice__pic">
                <img
                  :src="preset.image"
                  alt=""
                  width="512"
                  height="512"
                  loading="lazy"
                  decoding="async"
                />
                <i aria-hidden="true">
                  <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4">
                    <path d="m5 12.5 4.3 4.3L19 7" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </i>
              </span>
              <span class="avatar-choice__copy">
                <strong>{{ preset.name }}</strong>
                <small>{{ preset.caption }}</small>
              </span>
            </button>
          </div>

          <div v-else class="avatar-uploader">
            <input
              ref="fileInput"
              class="avatar-uploader__input"
              type="file"
              accept="image/jpeg,image/png"
              @change="handleFile"
            />
            <div
              v-if="!cropSource"
              class="avatar-drop"
              role="button"
              tabindex="0"
              @click="openFilePicker"
              @keydown.enter.prevent="openFilePicker"
              @keydown.space.prevent="openFilePicker"
            >
              <span class="avatar-drop__icon" aria-hidden="true">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4">
                  <path
                    d="M12 16V5m0 0L8 9m4-4 4 4M5 15v3.5h14V15"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                  />
                </svg>
              </span>
              <strong>把旅途里的好照片带进来</strong>
              <span>点击选择本机照片，JPG / PNG，最大 2MB</span>
              <em>选择旅行照片</em>
            </div>

            <div v-else class="crop-editor">
              <div
                class="crop-view"
                :class="{ 'is-dragging': dragging }"
                role="application"
                tabindex="0"
                aria-label="头像裁剪取景框，拖动照片调整位置"
                @pointerdown="startDrag"
                @pointermove="moveDrag"
                @pointerup="endDrag"
                @pointercancel="endDrag"
                @wheel.prevent="onCropWheel"
              >
                <img
                  :src="cropSource.url"
                  :style="cropImageStyle"
                  alt="待裁剪的旅行照片"
                  draggable="false"
                />
                <span class="crop-view__outer" aria-hidden="true"></span>
                <span class="crop-view__ring" aria-hidden="true"></span>
                <span class="crop-view__hint" aria-hidden="true">拖动照片 · 调整取景</span>
              </div>
              <div class="crop-controls">
                <div class="crop-file">
                  <span class="crop-file__badge" aria-hidden="true">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
                      <rect x="3.5" y="5" width="17" height="14" rx="4" />
                      <circle cx="9" cy="10" r="1.5" />
                      <path
                        d="m5.5 16.5 4.5-4 3 2.5 2.5-2 3 3.5"
                        stroke-linecap="round"
                        stroke-linejoin="round"
                      />
                    </svg>
                  </span>
                  <div>
                    <strong>{{ cropSource.fileName }}</strong>
                    <small>已进入圆形取景，可以拖动与缩放</small>
                  </div>
                </div>
                <label class="crop-zoom">
                  <span
                    ><span>画面缩放</span><b>{{ crop.zoomPercent }}%</b></span
                  >
                  <input
                    type="range"
                    min="100"
                    max="260"
                    step="2"
                    :value="crop.zoomPercent"
                    aria-label="头像画面缩放"
                    @input="onZoomInput"
                  />
                </label>
                <div class="crop-tips">
                  <span><i aria-hidden="true">↔</i>按住图片拖动位置</span>
                  <span><i aria-hidden="true">＋</i>滚轮或滑块缩放</span>
                </div>
                <div class="crop-actions">
                  <button type="button" @click="resetCrop">重置构图</button>
                  <button type="button" @click="openFilePicker">换一张照片</button>
                </div>
              </div>
            </div>
          </div>
        </div>

        <footer class="avatar-studio__foot">
          <p v-if="error" class="avatar-studio__error" role="alert">{{ error }}</p>
          <p v-else class="avatar-studio__tip">
            <span aria-hidden="true">✦</span> 保存后会立即同步到当前登录会话与个人中心
          </p>
          <div>
            <button
              type="button"
              class="avatar-btn avatar-btn--ghost"
              :disabled="saving"
              @click="close"
            >
              取消
            </button>
            <button
              type="button"
              class="avatar-btn avatar-btn--primary"
              :disabled="saving || !canSave"
              @click="saveAvatar"
            >
              <span v-if="saving" class="avatar-btn__spinner" aria-hidden="true"></span>
              {{ saving ? '正在保存…' : mode === 'preset' ? '设为我的头像' : '裁剪并设为头像' }}
              <svg
                v-if="!saving"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.9"
                aria-hidden="true"
              >
                <path d="M5 12h13M13 7l5 5-5 5" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>
          </div>
        </footer>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.avatar-overlay {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: grid;
  padding: 18px;
  overflow-y: auto;
  place-items: center;
  background: rgba(1, 10, 15, 0.76);
  -webkit-backdrop-filter: blur(12px);
  backdrop-filter: blur(12px);
  animation: avatar-overlay-in 0.24s ease both;
}

.avatar-studio {
  width: min(800px, 100%);
  max-height: calc(100dvh - 36px);
  overflow: auto;
  border: 1px solid rgba(255, 226, 178, 0.24);
  border-radius: 30px;
  outline: none;
  background:
    radial-gradient(70% 60% at 15% 0%, rgba(39, 152, 139, 0.22), transparent 62%),
    linear-gradient(148deg, rgba(13, 46, 52, 0.985), rgba(3, 22, 29, 0.99));
  color: #f8f1e3;
  box-shadow:
    0 44px 110px -30px rgba(0, 0, 0, 0.96),
    inset 0 1px 0 rgba(255, 245, 225, 0.14);
  animation: avatar-studio-in 0.44s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.avatar-studio::-webkit-scrollbar {
  width: 6px;
}

.avatar-studio::-webkit-scrollbar-thumb {
  border-radius: 999px;
  background: rgba(112, 214, 198, 0.36);
}

.avatar-studio__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  padding: 25px 28px 16px;
}

.avatar-studio__head p {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 7px;
  color: #ffda9d;
  font-family: 'Aptos', 'Segoe UI', sans-serif;
  font-size: 9px;
  font-weight: 600;
  letter-spacing: 0.24em;
}

.avatar-studio__head p span {
  color: rgba(255, 218, 157, 0.55);
  font-size: 9px;
}

.avatar-studio__head h2 {
  margin: 0;
  color: #fff7e8;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', 'SimSun', serif;
  font-size: clamp(24px, 3vw, 32px);
  font-weight: 400;
  letter-spacing: 0.08em;
}

.avatar-studio__close {
  display: grid;
  flex: 0 0 auto;
  width: 36px;
  height: 36px;
  padding: 0;
  place-items: center;
  border: 1px solid rgba(148, 212, 201, 0.18);
  border-radius: 50%;
  background: rgba(5, 29, 36, 0.58);
  color: rgba(227, 240, 231, 0.7);
  cursor: pointer;
  transition:
    color 0.22s ease,
    border-color 0.22s ease,
    transform 0.22s ease;
}

.avatar-studio__close svg {
  width: 17px;
  height: 17px;
}

.avatar-studio__close:hover:not(:disabled) {
  border-color: rgba(255, 214, 148, 0.48);
  color: #ffda9d;
  transform: rotate(6deg);
}

.avatar-studio__body {
  padding: 0 28px 20px;
}

.avatar-showcase {
  display: flex;
  align-items: center;
  gap: 22px;
  margin-bottom: 17px;
  padding: 16px 20px;
  border: 1px solid rgba(148, 212, 201, 0.11);
  border-radius: 22px;
  background: linear-gradient(125deg, rgba(10, 42, 48, 0.62), rgba(4, 25, 32, 0.36));
}

.avatar-showcase__ring {
  position: relative;
  flex: 0 0 auto;
  width: 112px;
  height: 112px;
  overflow: hidden;
  border: 2px solid rgba(255, 225, 173, 0.66);
  border-radius: 50%;
  background: #0a2d35;
  box-shadow:
    0 0 0 5px rgba(255, 218, 155, 0.07),
    0 20px 38px -16px rgba(0, 0, 0, 0.86),
    0 0 34px -10px rgba(255, 194, 122, 0.42);
}

.avatar-showcase__image,
.avatar-showcase__crop,
.avatar-showcase__empty {
  width: 100%;
  height: 100%;
}

.avatar-showcase__image img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.avatar-showcase__crop {
  position: relative;
  overflow: hidden;
}

.crop-scene {
  position: relative;
  width: 300px;
  height: 300px;
  overflow: hidden;
  border-radius: 50%;
  background: #071a20;
}

.crop-scene--mini {
  transform: scale(0.36);
  transform-origin: 0 0;
}

.crop-scene img {
  position: absolute;
  top: 0;
  left: 0;
  max-width: none;
  max-height: none;
  transform-origin: 0 0;
  pointer-events: none;
}

.avatar-showcase__empty {
  display: grid;
  place-items: center;
  background: radial-gradient(circle at 35% 25%, rgba(80, 200, 180, 0.3), rgba(5, 28, 36, 0.92));
  color: rgba(255, 220, 164, 0.65);
}

.avatar-showcase__empty svg {
  width: 43px;
  height: 43px;
}

.avatar-showcase__shine {
  position: absolute;
  top: -28%;
  left: -12%;
  width: 68%;
  height: 75%;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 255, 255, 0.24), transparent 68%);
  pointer-events: none;
  transform: rotate(-24deg);
}

.avatar-showcase__copy {
  display: grid;
  gap: 5px;
  min-width: 0;
}

.avatar-showcase__copy small {
  color: rgba(255, 218, 157, 0.62);
  font-family: 'Georgia', serif;
  font-size: 9px;
  letter-spacing: 0.2em;
}

.avatar-showcase__copy strong {
  color: #fff1d9;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 23px;
  font-weight: 500;
  letter-spacing: 0.055em;
  line-height: 1.3;
}

.avatar-showcase__copy span {
  color: rgba(208, 230, 221, 0.65);
  font-size: 12px;
  letter-spacing: 0.025em;
  line-height: 1.75;
}

.avatar-tabs {
  display: inline-flex;
  gap: 4px;
  margin-bottom: 15px;
  padding: 4px;
  border: 1px solid rgba(148, 212, 201, 0.12);
  border-radius: 15px;
  background: rgba(1, 14, 20, 0.5);
}

.avatar-tabs button {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-height: 36px;
  padding: 7px 13px;
  border: 1px solid transparent;
  border-radius: 11px;
  background: transparent;
  color: rgba(215, 232, 225, 0.6);
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition:
    color 0.24s ease,
    background 0.24s ease,
    border-color 0.24s ease;
}

.avatar-tabs button svg {
  width: 15px;
  height: 15px;
}

.avatar-tabs button span {
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.07);
  color: rgba(213, 231, 223, 0.5);
  font-size: 9px;
  font-weight: 500;
}

.avatar-tabs button:hover {
  color: #fff0d5;
}

.avatar-tabs button.is-active {
  border-color: rgba(255, 226, 174, 0.3);
  background: linear-gradient(125deg, rgba(255, 214, 147, 0.18), rgba(84, 194, 177, 0.12));
  color: #ffe0a3;
  box-shadow: inset 0 1px 0 rgba(255, 248, 231, 0.11);
}

.avatar-tabs button.is-active span {
  background: rgba(255, 218, 157, 0.14);
  color: #ffe0a3;
}

.avatar-gallery {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.avatar-choice {
  position: relative;
  display: grid;
  justify-items: center;
  gap: 7px;
  padding: 12px 8px 10px;
  border: 1px solid rgba(156, 213, 202, 0.111);
  border-radius: 19px;
  background: rgba(4, 27, 34, 0.42);
  color: inherit;
  font-family: inherit;
  cursor: pointer;
  transition:
    transform 0.3s cubic-bezier(0.22, 1, 0.36, 1),
    border-color 0.25s ease,
    background 0.25s ease,
    box-shadow 0.3s ease;
}

.avatar-choice:hover:not(:disabled) {
  border-color: rgba(255, 221, 163, 0.3);
  background: rgba(14, 52, 57, 0.68);
  transform: translateY(-3px);
}

.avatar-choice.is-selected {
  border-color: color-mix(in srgb, var(--choice-tone) 68%, transparent);
  background: linear-gradient(
    145deg,
    color-mix(in srgb, var(--choice-tone) 13%, transparent),
    rgba(5, 30, 36, 0.68)
  );
  box-shadow:
    0 0 0 3px color-mix(in srgb, var(--choice-tone) 10%, transparent),
    0 16px 30px -20px rgba(0, 0, 0, 0.9);
}

.avatar-choice__pic {
  position: relative;
  display: block;
  width: 92px;
  height: 92px;
  border-radius: 50%;
  transition: transform 0.35s cubic-bezier(0.22, 1, 0.36, 1);
}

.avatar-choice:hover .avatar-choice__pic {
  transform: scale(1.035) rotate(-2deg);
}

.avatar-choice__pic img {
  display: block;
  width: 100%;
  height: 100%;
  border: 1px solid rgba(255, 243, 220, 0.28);
  border-radius: 50%;
  object-fit: cover;
  box-shadow: 0 10px 24px -13px rgba(0, 0, 0, 0.85);
}

.avatar-choice__pic i {
  position: absolute;
  right: 0;
  bottom: 1px;
  display: grid;
  width: 24px;
  height: 24px;
  place-items: center;
  border: 2px solid #0a2a31;
  border-radius: 50%;
  background: linear-gradient(135deg, #ffe2ad, #e7a763);
  color: #072129;
  opacity: 0;
  transform: scale(0.5);
  transition:
    opacity 0.22s ease,
    transform 0.3s cubic-bezier(0.22, 1, 0.36, 1);
}

.avatar-choice__pic i svg {
  width: 13px;
  height: 13px;
}

.avatar-choice.is-selected .avatar-choice__pic i {
  opacity: 1;
  transform: scale(1);
}

.avatar-choice__copy {
  display: grid;
  gap: 2px;
  text-align: center;
}

.avatar-choice__copy strong {
  color: #f7efde;
  font-size: 13px;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.avatar-choice__copy small {
  overflow: hidden;
  max-width: 100%;
  color: rgba(203, 226, 217, 0.52);
  font-size: 9.5px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.avatar-choice.is-selected .avatar-choice__copy strong {
  color: var(--choice-tone);
}

.avatar-uploader__input {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
}

.avatar-drop {
  display: grid;
  justify-items: center;
  gap: 6px;
  padding: 24px 20px 22px;
  border: 1px dashed rgba(137, 221, 206, 0.28);
  border-radius: 20px;
  background:
    radial-gradient(62% 70% at 50% 0%, rgba(57, 177, 162, 0.13), transparent 70%),
    rgba(4, 26, 33, 0.42);
  text-align: center;
  cursor: pointer;
  transition:
    border-color 0.25s ease,
    background 0.25s ease;
}

.avatar-drop:hover,
.avatar-drop:focus-visible {
  border-color: rgba(255, 218, 157, 0.5);
  background:
    radial-gradient(62% 70% at 50% 0%, rgba(255, 205, 137, 0.1), transparent 70%),
    rgba(7, 36, 42, 0.64);
}

.avatar-drop__icon {
  display: grid;
  width: 44px;
  height: 44px;
  margin-bottom: 3px;
  place-items: center;
  border: 1px solid rgba(255, 222, 168, 0.28);
  border-radius: 15px;
  background: rgba(255, 213, 147, 0.09);
  color: #ffdb9f;
}

.avatar-drop__icon svg {
  width: 24px;
  height: 24px;
}

.avatar-drop strong {
  color: #fbf1de;
  font-size: 15px;
  font-weight: 500;
  letter-spacing: 0.04em;
}

.avatar-drop > span:not(.avatar-drop__icon) {
  color: rgba(204, 227, 218, 0.56);
  font-size: 11px;
}

.avatar-drop em {
  margin-top: 7px;
  padding: 8px 18px;
  border: 1px solid rgba(255, 242, 218, 0.45);
  border-radius: 999px;
  background: linear-gradient(125deg, #ffe4b5, #f5c17f 55%, #e6a15c);
  color: #072129;
  font-size: 11px;
  font-style: normal;
  font-weight: 800;
  letter-spacing: 0.04em;
}

.crop-editor {
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 16px;
  border: 1px solid rgba(148, 212, 201, 0.13);
  border-radius: 22px;
  background: rgba(3, 23, 30, 0.5);
}

.crop-view {
  position: relative;
  flex: 0 0 auto;
  width: 300px;
  height: 300px;
  overflow: hidden;
  border-radius: 50%;
  outline: none;
  background: #071a20;
  box-shadow:
    0 0 0 1px rgba(255, 224, 168, 0.32),
    0 22px 45px -24px rgba(0, 0, 0, 0.92);
  cursor: grab;
  touch-action: none;
  user-select: none;
}

.crop-view:focus-visible {
  box-shadow:
    0 0 0 3px rgba(255, 214, 148, 0.46),
    0 22px 45px -24px rgba(0, 0, 0, 0.92);
}

.crop-view.is-dragging {
  cursor: grabbing;
}

.crop-view > img {
  position: absolute;
  top: 0;
  left: 0;
  max-width: none;
  max-height: none;
  transform-origin: 0 0;
  pointer-events: none;
  will-change: transform;
}

.crop-view__ring {
  position: absolute;
  inset: 0;
  border: 1px solid rgba(255, 246, 224, 0.64);
  border-radius: 50%;
  box-shadow: inset 0 0 0 1px rgba(4, 26, 32, 0.28);
  pointer-events: none;
}

.crop-view__outer {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  box-shadow: inset 0 0 36px rgba(1, 13, 18, 0.38);
  pointer-events: none;
}

.crop-view__hint {
  position: absolute;
  bottom: 20px;
  left: 50%;
  padding: 4px 10px;
  border: 1px solid rgba(255, 244, 222, 0.18);
  border-radius: 999px;
  background: rgba(2, 17, 23, 0.64);
  color: rgba(255, 240, 214, 0.82);
  font-size: 9px;
  letter-spacing: 0.08em;
  pointer-events: none;
  transform: translateX(-50%);
  white-space: nowrap;
  opacity: 0;
  transition: opacity 0.25s ease;
}

.crop-view:hover .crop-view__hint,
.crop-view.is-dragging .crop-view__hint {
  opacity: 1;
}

.crop-controls {
  display: grid;
  flex: 1;
  gap: 15px;
  min-width: 0;
}

.crop-file {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.crop-file__badge {
  display: grid;
  flex: 0 0 auto;
  width: 36px;
  height: 36px;
  place-items: center;
  border: 1px solid rgba(148, 212, 201, 0.17);
  border-radius: 11px;
  background: rgba(74, 188, 171, 0.11);
  color: #7ee4d4;
}

.crop-file__badge svg {
  width: 20px;
  height: 20px;
}

.crop-file > div {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.crop-file strong {
  overflow: hidden;
  color: #f9efdc;
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.crop-file small {
  color: rgba(205, 226, 218, 0.54);
  font-size: 10px;
}

.crop-zoom {
  display: grid;
  gap: 8px;
}

.crop-zoom > span {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: rgba(220, 236, 228, 0.68);
  font-size: 11px;
}

.crop-zoom b {
  color: #ffda9d;
  font-family: 'Georgia', serif;
  font-size: 13px;
  font-weight: 400;
}

.crop-zoom input {
  width: 100%;
  height: 4px;
  border: 0;
  border-radius: 999px;
  outline: none;
  background: linear-gradient(90deg, #67dac9, #ffd698);
  accent-color: #ffd698;
  cursor: pointer;
}

.crop-tips {
  display: grid;
  gap: 6px;
  color: rgba(206, 227, 220, 0.55);
  font-size: 10px;
}

.crop-tips span {
  display: flex;
  align-items: center;
  gap: 6px;
}

.crop-tips i {
  display: inline-grid;
  width: 17px;
  height: 17px;
  place-items: center;
  border-radius: 5px;
  background: rgba(255, 213, 147, 0.1);
  color: #ffda9d;
  font-size: 10px;
  font-style: normal;
}

.crop-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}

.crop-actions button {
  padding: 7px 11px;
  border: 1px solid rgba(137, 219, 204, 0.19);
  border-radius: 9px;
  background: rgba(64, 180, 163, 0.09);
  color: rgba(175, 235, 222, 0.88);
  font-family: inherit;
  font-size: 10px;
  cursor: pointer;
  transition:
    border-color 0.2s ease,
    background 0.2s ease,
    color 0.2s ease;
}

.crop-actions button:hover {
  border-color: rgba(255, 219, 157, 0.36);
  background: rgba(255, 207, 137, 0.09);
  color: #ffe0a3;
}

.avatar-studio__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 15px 28px 19px;
  border-top: 1px solid rgba(148, 212, 201, 0.1);
  background: rgba(2, 18, 24, 0.4);
}

.avatar-studio__foot > p {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  color: rgba(205, 228, 219, 0.55);
  font-size: 10.5px;
  line-height: 1.6;
}

.avatar-studio__foot > p span {
  color: #ffda9d;
}

.avatar-studio__foot > p.avatar-studio__error {
  color: #ff9c9c;
}

.avatar-studio__foot > div {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 9px;
}

.avatar-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 40px;
  padding: 9px 17px;
  border-radius: 12px;
  font-family: inherit;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.025em;
  cursor: pointer;
  transition:
    transform 0.24s cubic-bezier(0.22, 1, 0.36, 1),
    filter 0.24s ease,
    border-color 0.24s ease;
}

.avatar-btn svg {
  width: 16px;
  height: 16px;
  transition: transform 0.24s ease;
}

.avatar-btn:hover:not(:disabled) {
  transform: translateY(-2px);
}

.avatar-btn--ghost {
  border: 1px solid rgba(143, 211, 199, 0.16);
  background: rgba(8, 34, 41, 0.46);
  color: rgba(224, 238, 231, 0.76);
}

.avatar-btn--ghost:hover:not(:disabled) {
  border-color: rgba(255, 222, 167, 0.32);
  color: #ffda9d;
}

.avatar-btn--primary {
  border: 1px solid rgba(255, 244, 220, 0.52);
  background: linear-gradient(125deg, #ffe4b5, #f5c17f 55%, #e7a35f);
  color: #072129;
  box-shadow:
    0 14px 28px -15px rgba(241, 164, 90, 0.9),
    inset 0 1px 0 rgba(255, 255, 255, 0.55);
}

.avatar-btn--primary:hover:not(:disabled) {
  filter: brightness(1.055);
}

.avatar-btn--primary:hover:not(:disabled) svg {
  transform: translateX(3px);
}

.avatar-btn:disabled {
  cursor: not-allowed;
  filter: saturate(0.55);
  opacity: 0.55;
}

.avatar-btn__spinner {
  width: 13px;
  height: 13px;
  border: 2px solid rgba(7, 33, 41, 0.24);
  border-top-color: #072129;
  border-radius: 50%;
  animation: avatar-spin 0.7s linear infinite;
}

@keyframes avatar-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes avatar-studio-in {
  from {
    opacity: 0;
    transform: translate3d(0, 18px, 0) scale(0.978);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@keyframes avatar-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (max-width: 760px) {
  .avatar-overlay {
    align-items: start;
    padding: 10px;
  }

  .avatar-studio {
    max-height: calc(100dvh - 20px);
    border-radius: 24px;
  }

  .avatar-studio__head {
    padding: 20px 18px 13px;
  }

  .avatar-studio__body {
    padding: 0 16px 16px;
  }

  .avatar-showcase {
    gap: 15px;
    padding: 13px 14px;
    border-radius: 18px;
  }

  .avatar-showcase__ring {
    width: 88px;
    height: 88px;
  }

  .avatar-showcase__copy strong {
    font-size: 19px;
  }

  .avatar-showcase__copy span {
    font-size: 11px;
  }

  .avatar-gallery {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 8px;
  }

  .avatar-choice {
    grid-template-columns: auto 1fr;
    align-items: center;
    justify-items: start;
    gap: 10px;
    padding: 9px 10px;
    text-align: left;
  }

  .avatar-choice__pic {
    width: 64px;
    height: 64px;
  }

  .avatar-choice__copy {
    text-align: left;
  }

  .crop-editor {
    flex-direction: column;
    gap: 18px;
    padding: 14px 0;
  }

  .crop-view {
    width: 300px;
    height: 300px;
  }

  .crop-controls {
    width: 100%;
    padding: 0 14px;
  }

  .avatar-studio__foot {
    flex-direction: column;
    align-items: stretch;
    gap: 11px;
    padding: 13px 18px 17px;
  }

  .avatar-studio__foot > div {
    justify-content: flex-end;
  }
}

@media (prefers-reduced-motion: reduce) {
  .avatar-overlay,
  .avatar-studio,
  .avatar-btn__spinner {
    animation: none;
  }

  .avatar-choice,
  .avatar-choice__pic,
  .avatar-btn,
  .avatar-studio__close {
    transition: none;
  }
}
</style>
