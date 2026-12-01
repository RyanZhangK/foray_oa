<script setup lang="ts">
import { onMounted, ref } from "vue";
import { clearSession, fetchFeishuAuthorizeUrl, login, loginWithFeishu } from "../../shared/element/session";

const emit = defineEmits<{ (event: "done"): void }>();

const username = ref("");
const password = ref("");
const error = ref("");
const busy = ref(false);
const feishuBusy = ref(false);
const feishuHint = ref("");
const feishuMock = ref(false);

async function submit(): Promise<void> {
  if (busy.value) return;
  error.value = "";
  if (!username.value.trim() || !password.value) {
    error.value = "请填写账号与密码";
    return;
  }
  busy.value = true;
  try {
    clearSession();
    await login(username.value.trim(), password.value);
    emit("done");
  } catch (problem) {
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    busy.value = false;
  }
}

async function startFeishu(): Promise<void> {
  if (feishuBusy.value) return;
  error.value = "";
  feishuBusy.value = true;
  try {
    const target = await fetchFeishuAuthorizeUrl();
    feishuMock.value = target.mock;
    feishuHint.value = target.mock ? `未配置飞书凭据，走本地模拟登录：${target.degradeReason ?? "原因未知"}` : "";
    window.location.href = target.authorizeUrl;
  } catch (problem) {
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    feishuBusy.value = false;
  }
}

async function consumeCallback(): Promise<void> {
  const params = new URLSearchParams(window.location.search);
  const state = params.get("state");
  const code = params.get("code");
  if (!state || !code) return;
  busy.value = true;
  try {
    await loginWithFeishu(state, code);
    emit("done");
  } catch (problem) {
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    busy.value = false;
    window.history.replaceState(null, "", window.location.pathname);
  }
}

onMounted(() => {
  void consumeCallback();
});
</script>

<template>
  <div class="login-shell">
    <el-card v-loading="busy || feishuBusy" element-loading-text="请稍候…" class="login-card" shadow="always">
      <template #header>
        <div class="row" style="justify-content: space-between">
          <h2 class="login-title">Foray OA</h2>
          <el-tag type="primary" effect="plain">战队内部</el-tag>
        </div>
      </template>

      <el-form label-position="top" @submit.prevent="submit">
        <el-form-item label="账号">
          <el-input v-model="username" autocomplete="username" placeholder="飞书登录名" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input v-model="password" type="password" autocomplete="current-password" placeholder="密码" show-password />
        </el-form-item>

        <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />

        <el-button type="primary" class="login-submit" :disabled="busy" native-type="submit">登录</el-button>
        <el-button class="login-submit" :disabled="feishuBusy" @click="startFeishu">用飞书登录</el-button>

        <p v-if="feishuHint" class="t-micro login-hint">{{ feishuHint }}</p>
      </el-form>
    </el-card>
  </div>
</template>

<style scoped>
.login-card {
  width: min(420px, calc(100vw - 48px));
}
.login-title {
  margin: 0;
  font-size: var(--fs-20);
  font-weight: 700;
  color: var(--c-ink);
}
.login-submit {
  width: 100%;
}
.login-submit + .login-submit {
  margin-left: 0;
  margin-top: var(--sp-2);
}
.login-hint {
  color: var(--c-text-3);
  line-height: 1.6;
}
</style>