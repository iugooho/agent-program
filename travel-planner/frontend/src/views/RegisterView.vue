<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'

import type { CaptchaAnswer } from '@/api/captcha'
import { AuthApiError } from '@/api/auth'
import CaptchaChallenge from '@/components/CaptchaChallenge.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()

const submitting = ref(false)
const sendingCode = ref(false)
const countdown = ref(0)
const errorMessage = ref('')
const successMessage = ref('')
const captcha = ref<CaptchaAnswer | null>(null)
const captchaKey = ref(0)
let countdownTimer: ReturnType<typeof setInterval> | undefined

const form = reactive({
  username: '',
  password: '',
  email: '',
  emailCode: ''
})

const canSendCode = computed(() => countdown.value === 0 && !sendingCode.value)

async function submit(): Promise<void> {
  errorMessage.value = ''
  successMessage.value = ''
  submitting.value = true
  try {
    await auth.register(form.username, form.password, form.email, form.emailCode)
    await router.replace('/planner')
  } catch (error: unknown) {
    errorMessage.value = error instanceof Error ? error.message : '注册失败'
  } finally {
    submitting.value = false
  }
}

async function sendCode(): Promise<void> {
  errorMessage.value = ''
  successMessage.value = ''
  if (!form.email.trim()) {
    errorMessage.value = '请先填写邮箱'
    return
  }
  const currentCaptcha = captcha.value
  if (!currentCaptcha) {
    errorMessage.value = '请先输入图形验证码'
    return
  }
  sendingCode.value = true
  try {
    const result = await auth.sendRegisterCode(form.email, currentCaptcha)
    successMessage.value = `验证码已发送，${result.expiresIn / 60} 分钟内有效`
    startCountdown(result.retryAfterSeconds)
    captcha.value = null
    captchaKey.value += 1
  } catch (error: unknown) {
    if (error instanceof AuthApiError && (error.code === 1007 || error.code === 1012)) {
      startCountdown(60)
      errorMessage.value =
        error.code === 1007 ? '发送过于频繁，请 60 秒后重试' : '请求过于频繁，请 60 秒后重试'
    } else {
      errorMessage.value = error instanceof Error ? error.message : '验证码发送失败'
    }
    captcha.value = null
    captchaKey.value += 1
  } finally {
    sendingCode.value = false
  }
}

function startCountdown(seconds: number): void {
  countdown.value = seconds
  if (countdownTimer) {
    clearInterval(countdownTimer)
  }
  countdownTimer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0 && countdownTimer) {
      clearInterval(countdownTimer)
      countdownTimer = undefined
    }
  }, 1000)
}

onUnmounted(() => {
  if (countdownTimer) {
    clearInterval(countdownTimer)
  }
})
</script>

<template>
  <section class="register-shell">
    <div class="register-card">
      <div class="brand">
        <p class="eyebrow">TRAVEL PLANNER</p>
        <h1>创建旅行账号</h1>
        <p>验证邮箱后即可保存偏好、管理会话并生成个性化行程。</p>
      </div>

      <form class="register-form" @submit.prevent="submit">
        <label>
          登录账号
          <input
            v-model.trim="form.username"
            autocomplete="username"
            required
            minlength="4"
            maxlength="32"
            pattern="[A-Za-z0-9_]+"
            title="4-32 位字母、数字或下划线"
            placeholder="traveler_01"
          />
        </label>

        <label>
          密码
          <input
            v-model="form.password"
            type="password"
            autocomplete="new-password"
            required
            minlength="6"
            maxlength="64"
            placeholder="至少 6 位"
          />
        </label>

        <label>
          邮箱
          <input
            v-model.trim="form.email"
            type="email"
            autocomplete="email"
            required
            maxlength="254"
            placeholder="name@example.com"
          />
        </label>

        <div class="captcha-block">
          <span class="captcha-label">人机验证</span>
          <CaptchaChallenge
            :key="captchaKey"
            purpose="EMAIL_CODE"
            :reset-key="captchaKey"
            @changed="captcha = $event"
          />
          <p class="send-hint">先填邮箱、输入图中字符，再点“发送验证码”。</p>
        </div>

        <label>
          注册验证码
          <span class="code-row">
            <input
              v-model.trim="form.emailCode"
              inputmode="numeric"
              autocomplete="one-time-code"
              required
              pattern="[0-9]{6}"
              maxlength="6"
              placeholder="6 位验证码"
            />
            <button type="button" :disabled="!canSendCode" @click="sendCode">
              {{ countdown > 0 ? `${countdown}s 后重发` : sendingCode ? '发送中…' : '发送验证码' }}
            </button>
          </span>
        </label>

        <p v-if="errorMessage" class="message error" role="alert">{{ errorMessage }}</p>
        <p v-if="successMessage" class="message success">{{ successMessage }}</p>

        <button class="submit" type="submit" :disabled="submitting">
          {{ submitting ? '注册中…' : '注册并登录' }}
        </button>
      </form>

      <p class="hint">
        已有账号？
        <RouterLink to="/login">返回登录</RouterLink>
      </p>
    </div>
  </section>
</template>

<style scoped>
.register-shell {
  display: grid;
  min-height: calc(100vh - 130px);
  place-items: center;
  padding: 24px;
  background: transparent;
}

.register-card {
  width: min(100%, 480px);
  padding: 36px;
  border: 1px solid rgb(255 255 255 / 72%);
  border-radius: 24px;
  background: rgb(255 255 255 / 82%);
  box-shadow: 0 24px 80px rgb(15 23 42 / 18%);
  backdrop-filter: blur(18px);
}

.brand h1 {
  margin: 8px 0;
  color: #0f172a;
  font-size: 30px;
}

.brand p {
  color: #64748b;
  line-height: 1.7;
}

.eyebrow {
  margin: 0;
  color: #2563eb;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.16em;
}

.register-form {
  display: grid;
  gap: 18px;
  margin-top: 28px;
}

.captcha-block {
  display: grid;
  gap: 8px;
}

.captcha-label {
  color: #334155;
  font-size: 14px;
  font-weight: 600;
}

.send-hint {
  margin: 0;
  color: #64748b;
  font-size: 12px;
}

label {
  display: grid;
  gap: 8px;
  color: #334155;
  font-size: 14px;
  font-weight: 600;
}

input {
  width: 100%;
  box-sizing: border-box;
  padding: 12px 14px;
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  outline: none;
  font: inherit;
}

input:focus {
  border-color: #2563eb;
  box-shadow: 0 0 0 3px rgb(37 99 235 / 12%);
}

.code-row {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 10px;
}

.code-row button,
.submit {
  border: 0;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
}

.code-row button {
  padding: 0 14px;
  background: #e8efff;
  color: #1d4ed8;
  white-space: nowrap;
}

.code-row button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.submit {
  padding: 13px;
  background: #1d4ed8;
  color: #fff;
  font-weight: 700;
}

.submit:disabled {
  cursor: wait;
  opacity: 0.65;
}

.message {
  margin: 0;
  padding: 10px 12px;
  border-radius: 9px;
  font-size: 14px;
}

.message.error {
  background: #fff1f2;
  color: #be123c;
}

.message.success {
  background: #ecfdf5;
  color: #047857;
}

.hint {
  margin: 18px 0 0;
  color: #64748b;
  font-size: 13px;
  text-align: center;
}

.hint a {
  color: #1d4ed8;
  font-weight: 600;
}

/* 夜航主题：注册卡片延续登录页的深海磨砂与暖金行动焦点。 */
.register-shell {
  position: relative;
  min-height: calc(100vh - 78px);
  padding: clamp(30px, 6vh, 68px) 20px;
  isolation: isolate;
}

.register-shell::before {
  position: absolute;
  z-index: -1;
  width: min(70vw, 680px);
  aspect-ratio: 1;
  border-radius: 50%;
  background: radial-gradient(
    circle,
    rgb(59 201 183 / 16%),
    rgb(245 179 112 / 7%) 45%,
    transparent 68%
  );
  content: '';
}

.register-card {
  position: relative;
  width: min(100%, 490px);
  padding: clamp(28px, 4vw, 42px);
  overflow: hidden;
  border: 1px solid rgb(255 228 185 / 20%);
  border-radius: 30px;
  background: linear-gradient(145deg, rgb(12 42 48 / 78%), rgb(4 21 28 / 64%));
  box-shadow:
    0 44px 110px -32px rgb(0 0 0 / 86%),
    0 0 70px -30px rgb(81 218 202 / 30%),
    inset 0 1px 0 rgb(255 244 222 / 18%);
  -webkit-backdrop-filter: blur(18px) saturate(125%);
  backdrop-filter: blur(18px) saturate(125%);
  animation: auth-card-in 0.72s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.register-card::before {
  position: absolute;
  top: 0;
  right: 14%;
  left: 14%;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgb(255 224 172 / 78%), transparent);
  content: '';
}

.brand h1 {
  color: #fbf3e3;
  font-family: 'STZhongsong', 'Noto Serif SC', 'Songti SC', serif;
  font-size: 33px;
  font-weight: 500;
  letter-spacing: 0.06em;
  text-shadow: 0 8px 28px rgb(0 0 0 / 36%);
}

.brand p:not(.eyebrow) {
  color: rgb(218 235 227 / 61%);
  font-size: 13px;
}

.eyebrow {
  color: #ffda9f;
  font-size: 10px;
  letter-spacing: 0.24em;
}

.captcha-label,
label {
  color: rgb(224 238 229 / 78%);
  font-size: 13px;
  font-weight: 500;
}

.send-hint,
.hint {
  color: rgb(211 228 220 / 46%);
}

input {
  padding: 13px 15px;
  border: 1px solid rgb(158 212 201 / 17%);
  border-radius: 13px;
  background: rgb(1 14 20 / 48%);
  color: #fff6e6;
  caret-color: #ffd39a;
  transition:
    border-color 0.28s ease,
    box-shadow 0.28s ease,
    background 0.28s ease;
}

input::placeholder {
  color: rgb(203 223 216 / 32%);
}

input:focus {
  border-color: rgb(255 210 146 / 56%);
  background: rgb(2 18 24 / 68%);
  box-shadow:
    0 0 0 4px rgb(255 205 137 / 9%),
    0 14px 32px -22px rgb(255 185 105 / 65%);
}

.code-row button {
  border: 1px solid rgb(119 229 212 / 20%);
  border-radius: 13px;
  background: rgb(70 196 179 / 12%);
  color: #8de9dd;
  font-weight: 600;
  transition:
    border-color 0.25s ease,
    background 0.25s ease;
}

.code-row button:hover:not(:disabled) {
  border-color: rgb(119 229 212 / 42%);
  background: rgb(70 196 179 / 19%);
}

.submit {
  border: 1px solid rgb(255 247 226 / 48%);
  border-radius: 13px;
  padding: 14px;
  background: linear-gradient(125deg, #ffe5b7, #f6c380 52%, #e8a35f);
  color: #082128;
  font-weight: 800;
  letter-spacing: 0.06em;
  box-shadow:
    0 15px 32px -15px rgb(245 173 101 / 84%),
    inset 0 1px 0 rgb(255 255 255 / 55%);
  transition:
    transform 0.28s cubic-bezier(0.22, 1, 0.36, 1),
    box-shadow 0.28s ease,
    filter 0.28s ease;
}

.submit:hover:not(:disabled) {
  filter: brightness(1.045);
  box-shadow:
    0 20px 38px -15px rgb(245 173 101 / 94%),
    inset 0 1px 0 rgb(255 255 255 / 65%);
  transform: translateY(-2px);
}

.message.error {
  border: 1px solid rgb(255 133 146 / 18%);
  background: rgb(173 49 69 / 17%);
  color: #ffb4bd;
}

.message.success {
  border: 1px solid rgb(111 229 193 / 18%);
  background: rgb(39 160 129 / 15%);
  color: #8fe9cf;
}

.hint a {
  color: #ffdb9f;
  font-weight: 600;
}

@keyframes auth-card-in {
  from {
    opacity: 0;
    transform: translate3d(0, 16px, 0) scale(0.988);
  }
  to {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }
}

@media (prefers-reduced-motion: reduce) {
  .register-card {
    animation: none;
  }
}
</style>
