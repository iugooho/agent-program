<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { AuthApiError } from '@/api/auth'
import type { CaptchaAnswer } from '@/api/captcha'
import { landingRoute } from '@/auth/navigation'
import CaptchaChallenge from '@/components/CaptchaChallenge.vue'
import { useAuthStore } from '@/stores/auth'

type LoginMode = 'PASSWORD' | 'EMAIL_CODE'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const isDevelopment = import.meta.env.DEV

const mode = ref<LoginMode>('PASSWORD')
const submitting = ref(false)
const sendingCode = ref(false)
const countdown = ref(0)
const errorMessage = ref('')
const successMessage = ref('')
const emailCaptcha = ref<CaptchaAnswer | null>(null)
const emailCaptchaKey = ref(0)
const loginCaptchaRequired = ref(false)
const loginCaptcha = ref<CaptchaAnswer | null>(null)
const loginCaptchaKey = ref(0)
let countdownTimer: ReturnType<typeof setInterval> | undefined

const form = reactive({
  username: '',
  password: '',
  email: '',
  emailCode: ''
})

const canSendCode = computed(
  () => mode.value === 'EMAIL_CODE' && countdown.value === 0 && !sendingCode.value
)

const canSubmit = computed(() => !loginCaptchaRequired.value || loginCaptcha.value !== null)
const accountDeleted = computed(() => route.query.deleted === '1')

function switchMode(next: LoginMode): void {
  mode.value = next
  errorMessage.value = ''
  successMessage.value = ''
}

async function submit(): Promise<void> {
  errorMessage.value = ''
  successMessage.value = ''
  if (loginCaptchaRequired.value && !loginCaptcha.value) {
    errorMessage.value = '请先完成人机验证'
    return
  }
  submitting.value = true
  try {
    if (mode.value === 'PASSWORD') {
      await auth.loginWithPassword(
        form.username,
        form.password,
        loginCaptchaRequired.value ? (loginCaptcha.value ?? undefined) : undefined
      )
    } else {
      await auth.loginWithEmailCode(form.email, form.emailCode)
    }
    // 登录后统一进首页；后台账号从首页的后台入口卡片去运营后台。
    const isAdmin = auth.can('admin.console.access')
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
    if (isAdmin && redirect) {
      await router.replace(redirect)
    } else {
      await router.replace({ name: landingRoute() })
    }
  } catch (error: unknown) {
    if (error instanceof AuthApiError && (error.code === 1003 || error.code === 1010)) {
      loginCaptchaRequired.value = true
      loginCaptcha.value = null
      loginCaptchaKey.value += 1
      errorMessage.value =
        error.code === 1003 ? '账号或密码错误，请完成人机验证后重试' : '请完成人机验证后重试'
      return
    }
    if (error instanceof AuthApiError && error.code === 1011) {
      loginCaptcha.value = null
      loginCaptchaKey.value += 1
    }
    errorMessage.value = error instanceof Error ? error.message : '登录失败'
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
  const captcha = emailCaptcha.value
  if (!captcha) {
    errorMessage.value = '请先输入图形验证码'
    return
  }
  sendingCode.value = true
  try {
    const result = await auth.sendLoginCodeWithCaptcha(form.email, captcha)
    successMessage.value = '如果该邮箱已注册，验证码将发送，请注意查收'
    startCountdown(result.retryAfterSeconds)
    emailCaptcha.value = null
    emailCaptchaKey.value += 1
  } catch (error: unknown) {
    if (error instanceof AuthApiError && (error.code === 1007 || error.code === 1012)) {
      startCountdown(60)
      errorMessage.value =
        error.code === 1007 ? '发送过于频繁，请 60 秒后重试' : '请求过于频繁，请 60 秒后重试'
    } else {
      errorMessage.value = error instanceof Error ? error.message : '验证码发送失败'
    }
    if (error instanceof AuthApiError && (error.code === 1007 || error.code === 1011)) {
      emailCaptcha.value = null
      emailCaptchaKey.value += 1
    }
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
  <section class="login-shell">
    <div class="login-card">
      <div class="brand">
        <p class="eyebrow">TRAVEL PLANNER</p>
        <h1>登录旅行规划</h1>
        <p>登录后即可保存会话、复用偏好并生成完整个性化行程。</p>
      </div>

      <div class="mode-switch" role="tablist" aria-label="登录方式">
        <button
          type="button"
          :class="{ active: mode === 'PASSWORD' }"
          @click="switchMode('PASSWORD')"
        >
          账号密码
        </button>
        <button
          type="button"
          :class="{ active: mode === 'EMAIL_CODE' }"
          @click="switchMode('EMAIL_CODE')"
        >
          邮箱验证码
        </button>
      </div>

      <p v-if="accountDeleted" class="message success" role="status">
        账号已注销，登录会话和可识别个人资料已清理。
      </p>

      <form class="login-form" @submit.prevent="submit">
        <template v-if="mode === 'PASSWORD'">
          <label>
            登录账号
            <input v-model.trim="form.username" autocomplete="username" required maxlength="32" />
          </label>
          <label>
            密码
            <input
              v-model="form.password"
              type="password"
              autocomplete="current-password"
              required
              minlength="6"
              maxlength="64"
            />
          </label>
          <div v-if="loginCaptchaRequired" class="captcha-block">
            <span class="captcha-label">人机验证</span>
            <CaptchaChallenge
              :key="loginCaptchaKey"
              purpose="LOGIN"
              :reset-key="loginCaptchaKey"
              @changed="loginCaptcha = $event"
            />
          </div>
        </template>

        <template v-else>
          <label>
            邮箱
            <input v-model.trim="form.email" type="email" autocomplete="email" required />
          </label>
          <div class="captcha-block">
            <span class="captcha-label">发送验证码前的人机验证</span>
            <CaptchaChallenge
              :key="emailCaptchaKey"
              purpose="EMAIL_CODE"
              :reset-key="emailCaptchaKey"
              @changed="emailCaptcha = $event"
            />
            <p class="send-hint">先填邮箱、输入图中字符，再点“发送验证码”。</p>
          </div>
          <label>
            验证码
            <span class="code-row">
              <input
                v-model.trim="form.emailCode"
                inputmode="numeric"
                autocomplete="one-time-code"
                required
                maxlength="6"
              />
              <button type="button" :disabled="!canSendCode" @click="sendCode">
                {{
                  countdown > 0 ? `${countdown}s 后重发` : sendingCode ? '发送中…' : '发送验证码'
                }}
              </button>
            </span>
          </label>
        </template>

        <p v-if="errorMessage" class="message error" role="alert">{{ errorMessage }}</p>
        <p v-if="successMessage" class="message success">{{ successMessage }}</p>

        <button class="submit" type="submit" :disabled="submitting || !canSubmit">
          {{ submitting ? '登录中…' : '登录' }}
        </button>
      </form>

      <p v-if="isDevelopment && mode === 'PASSWORD'" class="hint">
        本地演示账号：普通用户 <code>demo</code>，管理员 <code>admin</code>
        <br />
        密码见本机 <code>APP_DEV_USER_PASSWORD</code> 和
        <code>APP_DEV_ADMIN_PASSWORD</code>
      </p>
      <p class="hint">
        还没有账号？
        <RouterLink to="/register">邮箱注册</RouterLink>
      </p>
    </div>
  </section>
</template>

<style scoped>
.login-shell {
  display: grid;
  min-height: calc(100vh - 130px);
  place-items: center;
  padding: 24px;
  background: transparent;
}

.login-card {
  width: min(100%, 460px);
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

.mode-switch {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  margin: 24px 0;
  padding: 4px;
  border-radius: 12px;
  background: #eef2f7;
}

.mode-switch button {
  padding: 10px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: #64748b;
  cursor: pointer;
}

.mode-switch button.active {
  background: #fff;
  color: #0f172a;
  box-shadow: 0 3px 10px rgb(15 23 42 / 10%);
}

.login-form {
  display: grid;
  gap: 18px;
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

code {
  padding: 2px 6px;
  border-radius: 5px;
  background: #f1f5f9;
  color: #0f172a;
}

/* 夜航主题：在原有表单结构上叠加深海玻璃与暖金焦点，不改登录逻辑。 */
.login-shell {
  position: relative;
  min-height: calc(100vh - 78px);
  padding: clamp(30px, 6vh, 68px) 20px;
  isolation: isolate;
}

.login-shell::before {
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

.login-card {
  position: relative;
  width: min(100%, 480px);
  padding: clamp(28px, 4vw, 43px);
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

.login-card::before {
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

.mode-switch {
  padding: 4px;
  border: 1px solid rgb(164 219 208 / 11%);
  background: rgb(1 13 19 / 54%);
  box-shadow: inset 0 2px 5px rgb(0 0 0 / 22%);
}

.mode-switch button {
  color: rgb(222 235 227 / 52%);
  font-size: 13px;
  font-weight: 600;
  transition:
    color 0.28s ease,
    background 0.28s ease,
    box-shadow 0.28s ease;
}

.mode-switch button.active {
  background: linear-gradient(135deg, rgb(57 186 170 / 24%), rgb(255 208 139 / 11%));
  color: #fff2d7;
  box-shadow:
    inset 0 0 0 1px rgb(149 229 214 / 15%),
    0 6px 18px -10px rgb(0 0 0 / 60%);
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

.code-row button,
.submit {
  border-radius: 13px;
}

.submit {
  padding: 14px;
  border: 1px solid rgb(255 247 226 / 48%);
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

code {
  background: rgb(140 220 206 / 12%);
  color: #ffe0ac;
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
  .login-card {
    animation: none;
  }
}
</style>
