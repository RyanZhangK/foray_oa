<script setup lang="ts">
/**
 * 设置 · 账号：只读身份信息 + 可改的联系方式。
 *
 * 三条硬约束：
 * 1. 保存成功后回读一次资料接口 —— 界面显示的是后端真存下来的值，不是本地表单；
 * 2. 失败时把后端 msg 落到最相关的字段旁（inline），而不是弹窗；
 * 3. 头像没有上传接口：显示当前头像 + 说明缺什么，不放一个点了没反应的按钮。
 */
import { computed, onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
import { formatStamp } from "../../api/foray";
import {
  failureOf,
  fetchProfile,
  sexText,
  SEX_OPTIONS,
  updateProfile,
  type PendingApi,
  type UserProfile,
} from "./api";
import AdminPending from "./AdminPending.vue";

const MOBILE_RE = /^1[3-9]\d{9}$/;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

const profile = ref<UserProfile | null>(null);
const loading = ref(false);
const loadFailure = ref<ReturnType<typeof failureOf> | null>(null);

const form = reactive({ nickname: "", mobile: "", email: "", sex: 0 });
const fieldErrors = reactive({ nickname: "", mobile: "", email: "" });
const formError = ref("");
const savedHint = ref("");
const saving = ref(false);

const AVATAR_APIS: PendingApi[] = [
  {
    method: "POST",
    path: "/admin-api/infra/file/upload",
    params: "multipart/form-data：file、directory=avatar",
    semantics:
      "文件服务上传入口，返回可访问的 URL。设置页缺的是「本人头像」这一步：上传拿 URL，再把 URL 写进下面的资料更新接口。当前工程未接文件服务，故不渲染上传按钮。",
  },
  {
    method: "PUT",
    path: "/admin-api/system/user/profile/update",
    params: "body 里的 avatar 字段（当前后端已支持该字段写入）",
    semantics: "资料更新接口已经能落 avatar，缺的只是上面的上传来源；两件接通后头像这一块才会出现「更换头像」。",
  },
];

const PROFILE_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/system/user/profile/get",
    semantics: "返回本人 id/username/nickname/mobile/email/sex/avatar/roles/dept，供设置页回显。",
  },
];

const pendingLoad = computed(() => loadFailure.value?.kind === "pending");
const expiredLoad = computed(() => loadFailure.value?.kind === "expired");
const deniedLoad = computed(() => loadFailure.value?.kind === "denied");

const identityRows = computed(() => {
  const value = profile.value;
  if (!value) return [];
  return [
    { label: "用户名", text: value.username },
    { label: "部门", text: value.dept?.name ?? "未分配" },
    { label: "角色", text: (value.roles ?? []).map((role) => role.name).join("、") || "未授予" },
    { label: "性别", text: sexText(value.sex) },
    { label: "上次登录", text: formatStamp(value.loginDate) },
    { label: "登录 IP", text: value.loginIp ?? "—" },
  ];
});

const avatarText = computed(() => (form.nickname || profile.value?.username || "?").slice(0, 1).toUpperCase());

function resetFieldErrors(): void {
  fieldErrors.nickname = "";
  fieldErrors.mobile = "";
  fieldErrors.email = "";
  formError.value = "";
}

function validate(): boolean {
  resetFieldErrors();
  const nickname = form.nickname.trim();
  if (!nickname) {
    fieldErrors.nickname = "昵称不能为空";
  } else if (nickname.length > 20) {
    fieldErrors.nickname = "昵称最多 20 个字";
  }
  const mobile = form.mobile.trim();
  if (mobile && !MOBILE_RE.test(mobile)) {
    fieldErrors.mobile = "手机号需要是 11 位大陆号码（1 开头）";
  }
  const email = form.email.trim();
  if (email && !EMAIL_RE.test(email)) {
    fieldErrors.email = "邮箱格式不正确（缺 @ 或域名）";
  }
  return !fieldErrors.nickname && !fieldErrors.mobile && !fieldErrors.email;
}

async function load(): Promise<void> {
  loading.value = true;
  loadFailure.value = null;
  savedHint.value = "";
  try {
    const data = await fetchProfile();
    profile.value = data;
    form.nickname = data.nickname ?? "";
    form.mobile = data.mobile ?? "";
    form.email = data.email ?? "";
    form.sex = data.sex ?? 0;
  } catch (error) {
    // 失败就清空：留着上一份资料 + 一条报错，会让人以为看到的是最新值。
    profile.value = null;
    loadFailure.value = failureOf(error);
  } finally {
    loading.value = false;
  }
}

async function submit(): Promise<void> {
  if (saving.value) return;
  if (!validate()) return;
  saving.value = true;
  formError.value = "";
  try {
    await updateProfile({
      nickname: form.nickname.trim(),
      mobile: form.mobile.trim(),
      email: form.email.trim(),
      sex: form.sex,
    });
    await load();
    savedHint.value = `资料已保存（${formatStamp(Date.now())}）`;
    ElMessage.success("资料已更新");
  } catch (error) {
    const failure = failureOf(error);
    if (failure.kind === "pending") {
      formError.value = "资料更新接口不可用，请稍后重试或联系维护员。";
    } else if (/手机|mobile/i.test(failure.message)) {
      fieldErrors.mobile = failure.message;
    } else if (/邮箱|邮件|email/i.test(failure.message)) {
      fieldErrors.email = failure.message;
    } else if (/昵称|姓名|nickname/i.test(failure.message)) {
      fieldErrors.nickname = failure.message;
    } else {
      formError.value = failure.message;
    }
  } finally {
    saving.value = false;
  }
}

function restore(): void {
  const value = profile.value;
  if (!value) return;
  resetFieldErrors();
  savedHint.value = "";
  form.nickname = value.nickname ?? "";
  form.mobile = value.mobile ?? "";
  form.email = value.email ?? "";
  form.sex = value.sex ?? 0;
}

onMounted(load);
</script>

<template>
  <section class="card acct">
    <header class="row-between acct-head">
      <div class="row">
        <h2 class="module-title">账号资料</h2>
        <el-tag type="success" size="small" effect="plain" disable-transitions>已接通</el-tag>
      </div>
      <span class="t-sub">GET /system/user/profile/get · PUT /system/user/profile/update</span>
    </header>

    <p v-if="loading" class="t-sm">正在读取资料…</p>

    <template v-else-if="profile">
      <div class="acct-identity">
        <el-avatar :size="48" class="acct-avatar">{{ avatarText }}</el-avatar>
        <div class="stack acct-identity-text">
          <p class="acct-name">{{ form.nickname || profile.username }}</p>
          <p class="t-sm">{{ profile.username }} · {{ profile.dept?.name ?? "未分配部门" }}</p>
        </div>
      </div>

      <dl class="acct-facts">
        <template v-for="item in identityRows" :key="item.label">
          <dt class="t-sub">{{ item.label }}</dt>
          <dd class="acct-fact">{{ item.text }}</dd>
        </template>
      </dl>

      <el-form class="acct-form" label-position="top" @submit.prevent="submit">
        <div class="acct-grid">
          <el-form-item label="用户名">
            <el-input :model-value="profile.username" disabled />
          </el-form-item>
          <el-form-item label="昵称" :error="fieldErrors.nickname" required>
            <el-input v-model="form.nickname" maxlength="20" show-word-limit placeholder="显示在待办、成员列表里的名字" />
          </el-form-item>
          <el-form-item label="手机号" :error="fieldErrors.mobile">
            <el-input v-model="form.mobile" maxlength="11" placeholder="11 位手机号，可留空" />
          </el-form-item>
          <el-form-item label="邮箱" :error="fieldErrors.email">
            <el-input v-model="form.email" placeholder="接收审批与周工时提醒，可留空" />
          </el-form-item>
          <el-form-item label="性别">
            <el-select v-model="form.sex" class="acct-sex">
              <el-option v-for="option in SEX_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
            </el-select>
          </el-form-item>
        </div>

        <p v-if="formError" class="note-err acct-formerr">{{ formError }}</p>
        <p v-if="savedHint" class="note-ok acct-saved">{{ savedHint }}</p>

        <div class="row acct-actions">
          <el-button type="primary" :disabled="saving" :aria-busy="saving" @click="submit">
            {{ saving ? "提交中…" : "保存资料" }}
          </el-button>
          <el-button :disabled="saving" @click="restore">重置</el-button>
          <span class="t-micro">保存后会自动回读一次资料接口，界面显示的是后端已落库的值。</span>
        </div>
      </el-form>

      <div class="acct-avatar-block">
        <div class="row">
          <el-tag type="warning" size="small" effect="plain" disable-transitions>头像上传待接入</el-tag>
          <span class="t-sm">当前展示首字母占位；上传入口等文件服务接通后再开放。</span>
        </div>
        <AdminPending
          tone="warning"
          title="头像上传缺少文件服务"
          description="资料接口已能写 avatar 字段，但没有可用的上传入口 —— 所以这里只展示当前头像，不放按钮。"
          :apis="AVATAR_APIS"
          ready="头像区变成「更换头像」：选择本地图片 → 上传拿到 URL → 随资料一起保存，失败时在头像下方 inline 报错。"
        />
      </div>
    </template>

    <AdminPending
      v-else-if="pendingLoad"
      tone="error"
      title="本人资料接口未接通"
      description="当前账号读不到自己的资料，下面所有字段都不做猜测填充。"
      :apis="PROFILE_APIS"
      ready="这一块变成完整的资料表单，并自动回读保存结果。"
    />

    <el-alert
      v-else-if="expiredLoad"
      type="error"
      :closable="false"
      show-icon
      title="登录状态已失效"
      description="请用页头的「退出」回到登录页重新登录，再回来修改资料。"
    />

    <el-alert
      v-else-if="deniedLoad"
      type="error"
      :closable="false"
      show-icon
      title="没有读取本人资料的权限"
      description="联系维护员确认账号授权；这不是资料为空。"
    />

    <el-alert
      v-else-if="loadFailure"
      type="error"
      :closable="false"
      show-icon
      title="读取资料失败"
      :description="loadFailure.message"
    />

    <div v-else class="empty">
      <p class="empty-title">资料未返回</p>
      <p class="empty-hint">接口返回成功但没有数据，请刷新页面或联系维护员。</p>
    </div>
  </section>
</template>

<style scoped>
.acct {
  display: grid;
  gap: var(--sp-4);
}

.acct-head {
  align-items: baseline;
}

.acct-identity {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
}

.acct-avatar {
  background: var(--c-primary-soft);
  color: var(--c-primary-text);
  font-weight: 700;
}

.acct-identity-text {
  gap: var(--sp-1);
}

.acct-name {
  margin: 0;
  font-size: var(--fs-15);
  font-weight: 600;
  color: var(--c-ink);
}

.acct-facts {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: var(--sp-2) var(--sp-4);
  margin: 0;
  padding: var(--sp-3) var(--sp-4);
  background: var(--c-surface);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.acct-facts dt,
.acct-facts dd {
  margin: 0;
}

.acct-fact {
  font-size: var(--fs-13);
  color: var(--c-text-2);
  font-variant-numeric: tabular-nums;
  margin-bottom: var(--sp-1);
}

.acct-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 0 var(--sp-4);
}

.acct-sex {
  width: 100%;
}

.acct-formerr,
.acct-saved {
  margin: 0 0 var(--sp-3);
}

.acct-actions {
  gap: var(--sp-3);
}

.acct-avatar-block {
  display: grid;
  gap: var(--sp-2);
  padding-top: var(--sp-4);
  border-top: 1px solid var(--c-hidden);
}
</style>