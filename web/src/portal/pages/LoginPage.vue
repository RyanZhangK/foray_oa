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
import { onMounted, ref } from "vue";
import {
  clearSession,
  fetchFeishuAuthorizeUrl,
  login,
  loginWithFeishu,
} from "../../shared/element/session";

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
    // 直接展示后端 msg，不自己编一套文案——密码错了要说清楚是密码错了
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    busy.value = false;
  }
}

/**
 * 飞书登录。
 *
 * 未配置凭据时后端会下发 mock 地址（`mock: true`）并说明缺哪个变量——本页据此提示，
 * 而不是自己判断「现在是不是开发环境」。配好凭据后这里会自动跳真飞书。
 */
async function startFeishu(): Promise<void> {
  if (feishuBusy.value) return;
  error.value = "";
  feishuBusy.value = true;
  try {
    const target = await fetchFeishuAuthorizeUrl();
    feishuMock.value = target.mock;
    feishuHint.value = target.mock
      ? `未配置飞书凭据，走本地模拟登录：${target.degradeReason ?? "原因未知"}`
      : "";
    // mock 地址不带域名前缀，真飞书地址是完整 URL，两种情况都直接跳
    window.location.href = target.authorizeUrl;
  } catch (problem) {
    error.value = problem instanceof Error ? problem.message : String(problem);
  } finally {
    feishuBusy.value = false;
  }
}

/**
 * 页面从飞书跳回来时带 `?state=...&code=...`：在这里换令牌，成功后交给 App。
 * 失败只提示不清空已保存的会话——用户可能本来就是登着的，误点旧链接不该被踢下线。
 */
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
    // 清掉地址栏里的票据，刷新页面不会重复换令牌
    window.history.replaceState(null, "", window.location.pathname);
  }
}

onMounted(() => {
  void consumeCallback();
});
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
        <button class="btn sec login-submit" type="button" :disabled="feishuBusy" @click="startFeishu">
          {{ feishuBusy ? "跳转中…" : "用飞书登录" }}
        </button>
        <p v-if="feishuHint" class="t-micro login-hint">{{ feishuHint }}</p>
        <p class="t-micro login-hint">
          账号由飞书通讯录一次性拉取后在本系统维护；账号被停用时登录会被拒绝。
        </p>
      </div>
    </form>
  </div>
</template>