/**
 * 登录页。
 *
 * 为什么要有：forayFetch 从 localStorage 取 `foray.accessToken`，而此前全工程
 * 没有写入它的地方——打开任何一页都是「账号未登录」，看着像后端坏了。
 * 这里补上唯一的写入口，并把令牌的读写都收进 session.ts。
 *
 * 样式只用设计系统已有类（零圆角、令牌色），不引 Element 表单组件：
 * 登录页只有一个账号一个密码，Element 的表单项间距与边框会和门户壳打架。
 */
<script setup lang="ts">
import { ref } from "vue";
import { login, clearSession } from "../../shared/element/session";

const emit = defineEmits<{ (event: "done"): void }>();

const username = ref("");
const password = ref("");
const error = ref("");
const busy = ref(false);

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
    // 直接展示后端 msg，不自己编一套文案——密码错了要说清楚是密码错了
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="login-shell">
    <form class="card login-card" @submit.prevent="submit">
      <div class="module-head">
        <h2>Foray OA</h2>
        <span class="module-tag">战队内部</span>
      </div>
      <div class="module-body">
        <label class="login-field">
          <span class="t-micro">账号</span>
          <input v-model="username" type="text" autocomplete="username" placeholder="飞书登录名" />
        </label>
        <label class="login-field">
          <span class="t-micro">密码</span>
          <input
            v-model="password"
            type="password"
            autocomplete="current-password"
            placeholder="密码"
          />
        </label>
        <p v-if="error" class="note-err">{{ error }}</p>
        <button class="btn login-submit" type="submit" :disabled="busy">
          {{ busy ? "登录中…" : "登录" }}
        </button>
        <p class="t-micro login-hint">
          账号由飞书通讯录一次性拉取后在本系统维护；账号被停用时登录会被拒绝。
        </p>
      </div>
    </form>
  </div>
</template>