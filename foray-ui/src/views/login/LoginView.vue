<script setup lang="ts">
/**
 * 登录页
 *
 * 真实职责：调 /system/auth/login，成功后由 user store 把真实 accessToken 写进
 * localStorage['foray:accessToken']，让后面的页面能进来。
 * 失败（账号密码错 / 网络不通 / 5xx）一律只显示后端 msg 并停在登录页：
 * 不写任何 token、不打开 mock、不跳转。
 *
 * 视觉：大留白 + 一张不透明卡（玻璃只用于侧栏/浮层，R4）；标题衬线 17px；
 * 全页唯一的彩色是状态点与聚焦环。
 */
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

const form = reactive({ username: '', password: '' })
const submitting = ref(false)
const errorMessage = ref('')

const redirect = computed(() => {
  const target = route.query.redirect
  return typeof target === 'string' && target.startsWith('/') ? target : '/overview'
})

const canSubmit = computed(
  () => form.username.trim().length > 0 && form.password.length > 0 && !submitting.value,
)

async function onSubmit() {
  if (!canSubmit.value) return
  errorMessage.value = ''
  submitting.value = true
  try {
    await userStore.login(form.username.trim(), form.password)
    await router.replace(redirect.value)
  } catch (error) {
    // 不论哪类失败都只如实显示：后端 msg（账号密码错、5xx 包装）或网络层文案。
    // 不写 token、不 enableMock、不跳转 —— 失败就停在登录页。
    const message = error instanceof Error ? error.message : String(error)
    // 后端 msg 已自带「登录失败，账号密码不正确」这类前缀，不再重复加「登录失败：」
    errorMessage.value = message || '请检查账号或密码。'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="login">
    <section class="login__card" aria-labelledby="login-title">
      <header class="login__head">
        <p class="login__brand">Foray</p>
        <h1 id="login-title" class="login__title">登录战队工作台</h1>
        <p class="login__desc">日程、考勤与采购在同一处。先用账号登录，没账号找队长开通。</p>
      </header>

      <form class="login__form" novalidate @submit.prevent="onSubmit">
        <label class="login__field">
          <span class="login__label">账号</span>
          <el-input
            v-model="form.username"
            size="small"
            autocomplete="username"
            placeholder="学号或姓名拼音"
            :disabled="submitting"
          />
        </label>

        <label class="login__field">
          <span class="login__label">密码</span>
          <el-input
            v-model="form.password"
            type="password"
            size="small"
            autocomplete="current-password"
            show-password
            placeholder="至少 6 位"
            :disabled="submitting"
          />
        </label>

        <p v-if="errorMessage" class="login__error" role="alert">{{ errorMessage }}</p>

        <el-button
          class="login__submit ds-btn--signal"
          type="primary"
          size="small"
          native-type="submit"
          :loading="submitting"
          :disabled="!canSubmit"
        >
          登录
        </el-button>
      </form>
    </section>
  </div>
</template>

<style scoped lang="scss">
.login {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: var(--space-6);
  background: var(--color-bg);
}

.login__card {
  width: 100%;
  max-width: 368px;
  padding: var(--space-8) var(--space-6);
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  border: 1px solid var(--color-line);
}

.login__head {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  margin-bottom: var(--space-6);
}

.login__brand {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-13);
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg-secondary);
}

.login__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  line-height: var(--line-height-tight);
  color: var(--color-fg);
}

.login__desc {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-body);
  color: var(--color-fg-secondary);
}

.login__form {
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.login__field {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.login__label {
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

.login__error {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-on-surface-fault);
}

.login__submit {
  margin-top: var(--space-2);
  width: 100%;
}

</style>
