<script setup lang="ts">
/**
 * 设置 · 安全：改密码（真能改）+ 会话管理（后端没有，如实标注）+ 退出登录（可用）。
 *
 * 判断口径来自实测：`PUT /system/user/profile/update-password` 存在且会校验旧密码
 * （旧密码错时返回 code 1002003005「用户密码校验失败」），所以改密码是**已接通**；
 * 而「查看登录设备 / 踢下线」在 yudao 侧只有带管理权限码的令牌管理接口，
 * 没有本人自助口径 —— 列为待接入，并写明要新增什么。
 */
import { reactive, ref } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { formatStamp } from "../../api/foray";
import { clearSession } from "../../element/session";
import { failureOf, updatePassword, type PendingApi } from "./api";
import AdminPending from "./AdminPending.vue";

const SESSION_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/foray/me/session/list",
    semantics:
      "列出本人当前有效的会话（设备 / UA / 最近活跃时间 / 是否本机）。yudao 的令牌管理接口要 oauth2 管理权限码，普通队员调不了，所以需要一层「本人自助」的封装。",
  },
  {
    method: "POST",
    path: "/admin-api/foray/me/session/kick",
    params: "body：accessToken 或 sessionId（必填）",
    semantics:
      "吊销指定会话。服务端必须先校验该会话属于调用者本人，否则这个接口等于「任意踢人」——这一条是接通的前置条件。",
  },
  {
    method: "GET",
    path: "/admin-api/system/login-log/page",
    params: "pageNo / pageSize（可选 result、createTime 区间）",
    permission: "权限码 system:login-log:query；且需按 loginUserId 过滤成本人",
    semantics: "登录历史：IP、UA、时间、成败。当前后端只有租户级管理口径，直接给本人用会泄露他人记录。",
  },
];

const PASSWORD_RULE = "8~16 位，且不能与当前密码相同";

const form = reactive({ oldPassword: "", newPassword: "", confirm: "" });
const fieldErrors = reactive({ oldPassword: "", newPassword: "", confirm: "" });
const formError = ref("");
const doneNote = ref("");
const saving = ref(false);

function resetFieldErrors(): void {
  fieldErrors.oldPassword = "";
  fieldErrors.newPassword = "";
  fieldErrors.confirm = "";
  formError.value = "";
}

function validate(): boolean {
  resetFieldErrors();
  if (!form.oldPassword) {
    fieldErrors.oldPassword = "请输入当前密码";
  }
  if (!form.newPassword) {
    fieldErrors.newPassword = "请输入新密码";
  } else if (form.newPassword.length < 8 || form.newPassword.length > 16) {
    fieldErrors.newPassword = `新密码需 ${PASSWORD_RULE}`;
  } else if (form.newPassword === form.oldPassword) {
    fieldErrors.newPassword = "新密码不能与当前密码相同";
  }
  if (!form.confirm) {
    fieldErrors.confirm = "请再输入一次新密码";
  } else if (form.confirm !== form.newPassword) {
    fieldErrors.confirm = "两次输入的新密码不一致";
  }
  return !fieldErrors.oldPassword && !fieldErrors.newPassword && !fieldErrors.confirm;
}

async function submitPassword(): Promise<void> {
  if (saving.value) return;
  if (!validate()) return;
  saving.value = true;
  doneNote.value = "";
  try {
    await updatePassword({ oldPassword: form.oldPassword, newPassword: form.newPassword });
    doneNote.value = `密码已更新（${formatStamp(Date.now())}）。当前登录状态仍然有效，如需立即作废请用下方「退出登录」。`;
    form.oldPassword = "";
    form.newPassword = "";
    form.confirm = "";
    ElMessage.success("密码已更新");
  } catch (error) {
    const failure = failureOf(error);
    // 后端 1002003005「用户密码校验失败」= 旧密码不对，这条必须落在旧密码字段旁。
    if (/密码校验失败|旧密码|原密码/.test(failure.message)) {
      fieldErrors.oldPassword = failure.message;
    } else if (/新密码|长度|password/i.test(failure.message)) {
      fieldErrors.newPassword = failure.message;
    } else if (failure.kind === "pending") {
      formError.value = "改密接口不可用，请稍后重试或联系维护员。";
    } else {
      formError.value = failure.message;
    }
  } finally {
    saving.value = false;
  }
}

async function signOut(): Promise<void> {
  try {
    await ElMessageBox.confirm("退出后需要重新登录才能继续操作。", "退出登录", {
      confirmButtonText: "退出",
      cancelButtonText: "取消",
      type: "warning",
    });
  } catch {
    // 用户取消：什么都不做，也不提示（取消不是错误）。
    return;
  }
  clearSession();
  window.location.hash = "";
  window.location.reload();
}
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">安全</h2>
        <el-tag type="success" size="small" effect="plain" disable-transitions>改密已接通</el-tag>
        <el-tag type="warning" size="small" effect="plain" disable-transitions>会话管理待接入</el-tag>
      </div>
      <span class="t-sub">PUT /system/user/profile/update-password</span>
    </header>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">修改密码</p>
        <span class="t-micro">{{ PASSWORD_RULE }}</span>
      </div>
      <el-form label-position="top" @submit.prevent="submitPassword">
        <div class="sec-grid">
          <el-form-item label="当前密码" :error="fieldErrors.oldPassword" required>
            <el-input v-model="form.oldPassword" type="password" show-password autocomplete="current-password" />
          </el-form-item>
          <el-form-item label="新密码" :error="fieldErrors.newPassword" required>
            <el-input v-model="form.newPassword" type="password" show-password autocomplete="new-password" />
          </el-form-item>
          <el-form-item label="确认新密码" :error="fieldErrors.confirm" required>
            <el-input v-model="form.confirm" type="password" show-password autocomplete="new-password" />
          </el-form-item>
        </div>

        <p v-if="formError" class="note-err sec-err">{{ formError }}</p>
        <p v-if="doneNote" class="note-ok sec-ok">{{ doneNote }}</p>

        <div class="row sec-actions">
          <el-button type="primary" :disabled="saving" :aria-busy="saving" @click="submitPassword">
            {{ saving ? "提交中…" : "更新密码" }}
          </el-button>
          <span class="t-micro">旧密码由服务端比对；错误信息直接显示在字段下方，不改写成「操作失败」。</span>
        </div>
      </el-form>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">会话与登录设备</p>
        <el-tag type="warning" size="small" effect="plain" disable-transitions>待接入</el-tag>
      </div>
      <AdminPending
        title="会话管理没有可用的本人自助接口"
        description="yudao 只有带管理权限码的令牌管理接口，没有「查我自己的登录设备 / 踢掉某一台」。在新增这层封装之前，这里不放按钮。"
        :apis="SESSION_APIS"
        ready="这里出现设备列表：设备名 / UA / 最近活跃 / 是否本机，每行一个「强制下线」，另有「退出其它设备」批量操作。"
      />
    </div>

    <div class="sec-block">
      <div class="row-between">
        <div class="stack sec-signout-copy">
          <p class="sec-title">退出登录</p>
          <p class="t-sm">清掉本机的令牌与用户缓存，回到登录页。已打开的其它设备不受影响。</p>
        </div>
        <el-button type="danger" plain @click="signOut">退出登录</el-button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.sec {
  display: grid;
  gap: var(--sp-4);
}

.sec-head {
  align-items: baseline;
}

.sec-block {
  display: grid;
  gap: var(--sp-3);
  padding-top: var(--sp-4);
  border-top: 1px solid var(--c-hidden);
}

.sec-block:first-of-type {
  padding-top: 0;
  border-top: none;
}

.sec-title {
  margin: 0;
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.sec-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 0 var(--sp-4);
}

.sec-err,
.sec-ok {
  margin: 0 0 var(--sp-3);
}

.sec-actions {
  gap: var(--sp-3);
}

.sec-signout-copy {
  gap: var(--sp-1);
}
</style>