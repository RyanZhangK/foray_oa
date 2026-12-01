<script setup lang="ts">
/**
 * 管理中心 · 通知发布。
 *
 * 三件事必须真：
 * 1. 范围预览里的「接收人数」只能来自 /foray/member/list 的真实统计，取不到就写「人数待确认」；
 * 2. 发布按钮真的调接口，失败就原样显示后端 msg，**绝不本地假装成功**；
 * 3. 无接口时整块给接口需求，而不是留一个看起来能用的表单。
 *
 * 本地没有任何「已发布通知」的缓存或降级 —— 通知是发给他人的副作用，
 * 本地伪造会让管理员以为自己通知过全队。
 */
import { computed, onMounted, reactive, ref, watch } from "vue";
import { ElMessage } from "element-plus";
import { fetchMyMenus } from "../../api/foray";
import {
  failureOf,
  fetchMemberList,
  fetchMyDeptIds,
  type ApiFailure,
  type PendingApi,
} from "./api";
import { groupLabel, visibleGroupCodes } from "./groups";
import { seesAllGroups } from "./roles";
import AdminPending from "./AdminPending.vue";

const NOTICE_APIS: PendingApi[] = [
  {
    method: "POST",
    path: "/admin-api/foray/notice/publish",
    params: "body：{ title, content, scopeType: 'ALL' | 'GROUPS', scopeDeptIds: number[] }",
    permission: "权限码需新增（建议 foray:notice:publish），仅站长",
    semantics:
      "按范围发布站内通知：服务端把 scopeDeptIds 展开成接收人并逐人投递，返回送达/失败统计。发布必须写一条操作审计，失败要能说清是哪一类失败（无接收人 / 部分人停用 / 投递异常）。",
  },
  {
    method: "GET",
    path: "/admin-api/foray/notice/page",
    params: "pageNo / pageSize / scopeType",
    semantics:
      "已发布通知列表与每条的实际送达情况。没有它，管理员发完就再也看不到「到底谁收到了」，也无法补发。",
  },
  {
    method: "GET",
    path: "/admin-api/foray/notice/my-page",
    params: "pageNo / pageSize（当前登录人收到的通知）",
    semantics:
      "接收端列表。页面启动时用它探测通知模块是否存在；同时它也是队员侧「我的通知」的数据源。",
  },
];

interface ScopeOption {
  code: string;
  label: string;
  deptId: number | null;
}

interface NoticeResult {
  deliveredCount?: number | null;
  failedCount?: number | null;
  failures?: Array<{ userId?: number | null; reason?: string | null }>;
}

const ROLE_UNKNOWN = "";

const title = ref("");
const content = ref("");
const scopeType = ref<"ALL" | "GROUPS">("ALL");
const picked = ref<string[]>([]);
const errors = reactive({ title: "", content: "", scope: "" });
const serverError = ref("");
const publishing = ref(false);
const serviceState = ref<"unknown" | "ok" | "pending">("unknown");
const serviceFailure = ref<ApiFailure | null>(null);

const role = ref(ROLE_UNKNOWN);
const scopeOptions = ref<ScopeOption[]>([]);
const groupLoadFailed = ref(false);

const recipientCount = ref<number | null>(null);
const counting = ref(false);
const countMessage = ref("");

const result = ref<NoticeResult | null>(null);
const resultFailure = ref<ApiFailure | null>(null);

const scopeText = computed(() => {
  if (scopeType.value === "ALL") return "全队（所有可见组）";
  if (picked.value.length === 0) return "未选择组";
  return picked.value.map((code) => groupLabel(code)).join("、");
});

const recipientText = computed(() => {
  if (counting.value) return "人数统计中…";
  if (recipientCount.value !== null) return `${recipientCount.value} 人`;
  return "人数待确认";
});

const selectedDeptIds = computed(() =>
  scopeOptions.value
    .filter((option) => picked.value.includes(option.code) && option.deptId !== null)
    .map((option) => option.deptId as number),
);

const canPublish = computed(() => scopeType.value === "ALL" || picked.value.length > 0);

async function countRecipients(): Promise<void> {
  counting.value = true;
  recipientCount.value = null;
  countMessage.value = "";
  const deptIds = scopeType.value === "ALL" ? scopeOptions.value.map((o) => o.deptId) : selectedDeptIds.value;
  const usable = deptIds.filter((id): id is number => id !== null && id !== undefined);
  if (usable.length === 0) {
    counting.value = false;
    countMessage.value = groupLoadFailed.value ? "组与部门 id 未取到，无法统计" : "未选择组";
    return;
  }
  try {
    recipientCount.value = (await fetchMemberList(usable)).length;
  } catch (error) {
    const failure = failureOf(error);
    countMessage.value = failure.kind === "pending" ? "成员统计接口未接通" : failure.message;
  } finally {
    counting.value = false;
  }
}

watch([scopeType, picked], () => {
  void countRecipients();
});

onMounted(async () => {
  // 通知模块是否存在：用只读的 my-page 探测（不能用 publish 探测，那会真的发通知）。
  try {
    const mine = await fetchMyMenus();
    role.value = mine.role ?? ROLE_UNKNOWN;
    const codes = visibleGroupCodes(role.value, mine.viewableGroups ?? []);
    let map: Record<string, number> = {};
    try {
      map = await fetchMyDeptIds();
    } catch {
      groupLoadFailed.value = true;
    }
    scopeOptions.value = codes.map((code) => ({
      code,
      label: groupLabel(code),
      deptId: map[groupLabel(code)] ?? null,
    }));
    if (scopeOptions.value.length > 0 && scopeOptions.value.every((option) => option.deptId === null)) {
      groupLoadFailed.value = true;
    }
    if (seesAllGroups(role.value)) scopeType.value = "ALL";
  } catch {
    groupLoadFailed.value = true;
  }

  try {
    await probeService();
  } finally {
    await countRecipients();
  }
});

/** 这些接口可能还不存在，404 会返回非 JSON —— forayFetch 会因此抛「非 JSON」，
 *  所以这里用裸 fetch，按 HTTP 状态判断「不存在」，再按 body.code 判断业务错误。 */
function noticeHeaders(): Record<string, string> {
  const token = localStorage.getItem("foray.accessToken") ?? "";
  const headers: Record<string, string> = { "Content-Type": "application/json", "tenant-id": "1" };
  if (token) headers.Authorization = `Bearer ${token}`;
  return headers;
}

async function probeService(): Promise<void> {
  try {
    const response = await fetch("/admin-api/foray/notice/my-page?pageNo=1&pageSize=1", {
      headers: noticeHeaders(),
    });
    if (response.status === 404) {
      serviceState.value = "pending";
      return;
    }
    const body = (await response.json()) as { code: number; msg: string };
    if (body.code === 0) {
      serviceState.value = "ok";
      return;
    }
    if (/不存在|未实现|404/.test(body.msg)) {
      serviceState.value = "pending";
      return;
    }
    serviceFailure.value = { kind: "other", code: body.code, message: body.msg };
  } catch {
    serviceFailure.value = { kind: "other", code: 0, message: "通知模块探测失败（网络或服务不可达）" };
  }
}

function validate(): boolean {
  errors.title = "";
  errors.content = "";
  errors.scope = "";
  if (!title.value.trim()) errors.title = "请填写标题";
  else if (title.value.trim().length > 60) errors.title = "标题不超过 60 字";
  if (!content.value.trim()) errors.content = "请填写正文";
  else if (content.value.trim().length > 2000) errors.content = "正文不超过 2000 字";
  if (!canPublish.value) errors.scope = "至少选择接收组";
  return !errors.title && !errors.content && !errors.scope;
}

async function publish(): Promise<void> {
  if (publishing.value) return;
  if (!validate()) return;
  publishing.value = true;
  result.value = null;
  resultFailure.value = null;
  serverError.value = "";
  const body = {
    title: title.value.trim(),
    content: content.value.trim(),
    scopeType: scopeType.value,
    scopeDeptIds: scopeType.value === "GROUPS" ? selectedDeptIds.value : [],
  };
  try {
    const response = await fetch("/admin-api/foray/notice/publish", {
      method: "POST",
      headers: noticeHeaders(),
      body: JSON.stringify(body),
    });
    const payload = (await response.json()) as { code: number; msg: string; data: NoticeResult | null };
    if (payload.code !== 0) {
      const failure: ApiFailure = {
        kind: /不存在|未实现/.test(payload.msg) ? "pending" : payload.code === 403 ? "denied" : payload.code === 401 ? "expired" : "other",
        code: payload.code,
        message: payload.msg,
      };
      resultFailure.value = failure;
      if (failure.kind === "pending") serviceState.value = "pending";
      ElMessage.error(`发布失败：${payload.msg}`);
      return;
    }
    result.value = payload.data ?? {};
    ElMessage.success("通知已提交");
    title.value = "";
    content.value = "";
  } catch (error) {
    const failure = failureOf(error);
    resultFailure.value = failure;
    ElMessage.error(`发布失败：${failure.message}`);
  } finally {
    publishing.value = false;
  }
}
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">通知发布</h2>
        <el-tag
          v-if="serviceState === 'pending'"
          size="small"
          type="warning"
          effect="plain"
          disable-transitions
        >
          待接入
        </el-tag>
        <el-tag v-else-if="serviceState === 'ok'" size="small" type="success" effect="plain" disable-transitions>
          已接通
        </el-tag>
        <el-tag
          v-else-if="serviceState === 'unknown'"
          size="small"
          type="info"
          effect="plain"
          disable-transitions
        >
          接口未验证
        </el-tag>
      </div>
      <span class="t-sub">POST /foray/notice/publish</span>
    </header>

    <el-alert
      v-if="serviceState === 'unknown' && serviceFailure"
      type="warning"
      :closable="false"
      show-icon
      title="无法确认通知模块是否接通"
      :description="serviceFailure.message"
    />

    <el-alert
      v-if="serviceState === 'pending'"
      type="error"
      :closable="false"
      show-icon
      title="通知服务未接通：现在发布一定会失败"
      description="按钮仍然会真的调用接口（不做本地假装成功），失败信息原样显示。接口需求见本页底部。"
    />

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">发布表单</p>
        <span class="t-micro">标题 ≤ 60 字 · 正文 ≤ 2000 字</span>
      </div>
      <el-form label-position="top" @submit.prevent="publish">
        <el-form-item label="标题" :error="errors.title" required>
          <el-input v-model="title" maxlength="60" show-word-limit placeholder="一句话说清这条通知要大家做什么" />
        </el-form-item>
        <el-form-item label="正文" :error="errors.content" required>
          <el-input v-model="content" type="textarea" :rows="5" maxlength="2000" show-word-limit />
        </el-form-item>
        <el-form-item label="接收范围" :error="errors.scope" required>
          <div class="stack scope-block">
            <el-radio-group v-model="scopeType">
              <el-radio value="ALL">全队</el-radio>
              <el-radio value="GROUPS">按组</el-radio>
            </el-radio-group>
            <div v-if="scopeType === 'GROUPS'" class="scope-groups">
              <template v-for="option in scopeOptions" :key="option.code">
                <el-checkbox v-model="picked" :value="option.code" :disabled="option.deptId === null">
                  {{ option.label }}
                  <span v-if="option.deptId === null" class="muted">（部门 id 未取到）</span>
                </el-checkbox>
              </template>
              <p v-if="scopeOptions.length === 0" class="t-sm">没有可见组，无法按组发布。</p>
            </div>
          </div>
        </el-form-item>
        <div class="row sec-actions">
          <el-button type="primary" :disabled="publishing" :aria-busy="publishing" @click="publish">
            {{ publishing ? "发送中…" : "发布" }}
          </el-button>
          <span v-if="!canPublish" class="t-micro">未选范围时按钮可点，但会被校验拦下并说明原因</span>
        </div>
      </el-form>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">接收范围与人数预览</p>
        <el-tag size="small" type="info" effect="plain" disable-transitions>发布前核对</el-tag>
      </div>
      <div class="preview">
        <div class="preview-item">
          <span class="t-micro">范围</span>
          <span class="t-name">{{ scopeText }}</span>
        </div>
        <div class="preview-item">
          <span class="t-micro">接收人数</span>
          <span class="t-name">{{ recipientText }}</span>
        </div>
      </div>
      <p v-if="countMessage" class="t-sm">
        {{ countMessage }} —— 统计来自 GET /foray/member/list，取不到时不会用组数或估计值替代。
      </p>
    </div>

    <div v-if="result || resultFailure" class="sec-block">
      <div class="row-between">
        <p class="sec-title">发布结果</p>
        <el-tag
          :type="resultFailure ? 'danger' : 'success'"
          size="small"
          effect="plain"
          disable-transitions
        >
          {{ resultFailure ? "失败" : "已提交" }}
        </el-tag>
      </div>
      <el-alert
        v-if="resultFailure"
        type="error"
        :closable="false"
        show-icon
        :title="`未发布：${resultFailure.message}`"
        :description="
          resultFailure.kind === 'pending'
            ? '接口不存在（404）。这条通知没有发出去，也没有留下任何本地记录。'
            : resultFailure.kind === 'denied'
              ? '当前账号没有发布通知的权限。'
              : '后端明确拒绝；请按提示修正后重试，表单内容已保留。'
        "
      />
      <div v-else class="preview">
        <div class="preview-item">
          <span class="t-micro">送达</span>
          <span class="t-name">
            {{ result?.deliveredCount != null ? `${result.deliveredCount} 人` : "接口未返回送达数" }}
          </span>
        </div>
        <div class="preview-item">
          <span class="t-micro">失败</span>
          <span class="t-name">
            {{ result?.failedCount != null ? `${result.failedCount} 人` : "接口未返回失败数" }}
          </span>
        </div>
      </div>
      <ul v-if="result?.failures && result.failures.length > 0" class="fail-list">
        <li v-for="(item, index) in result.failures" :key="index" class="t-sm">
          用户 {{ item.userId ?? "未知" }}：{{ item.reason ?? "未说明原因" }}
        </li>
      </ul>
    </div>

    <div v-if="serviceState === 'pending'" class="sec-block">
      <AdminPending
        title="通知发布接口未接通"
        description="探测 GET /foray/notice/my-page 返回 404，说明通知模块尚未实现。下面是把这一块接通所需的接口清单。"
        :apis="NOTICE_APIS"
        ready="这里会先出现「已发布通知」列表（标题 / 范围 / 时间 / 送达情况），发布成功后自动刷新并显示送达与失败明细。"
      />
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

.scope-block {
  gap: var(--sp-2);
}

.scope-groups {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2) var(--sp-4);
}

.sec-actions {
  gap: var(--sp-3);
}

.preview {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--sp-3);
}

.preview-item {
  display: grid;
  gap: var(--sp-1);
  padding: var(--sp-3);
  background: var(--c-paper);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.fail-list {
  margin: 0;
  padding-left: var(--sp-5);
  color: var(--c-text-2);
}
</style>