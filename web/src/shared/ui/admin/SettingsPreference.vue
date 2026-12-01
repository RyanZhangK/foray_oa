<script setup lang="ts">
/**
 * 设置 · 个性化：主题 / 信息密度 / 动效 / 通知偏好。
 *
 * 这里最容易说假话，所以定了两条口径：
 * 1. 偏好接口 `/foray/preference` 还不存在（GET 返回 404）。读失败时降级到
 *    localStorage，并在页面顶部用 .t-sm 明说「当前仅保存在本机」——绝不显示「已同步」；
 * 2. 主题只有深色一套变量、密度也没有对应样式（样式文件不在本次改动范围），
 *    所以这两项只落偏好、不伪造视觉变化，旁边写清「后续版本生效」。
 */
import { onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
import { formatStamp } from "../../api/foray";
import {
  PREFERENCE_STORAGE_KEY,
  readPreference,
  writePreference,
  type PendingApi,
  type PreferencePayload,
} from "./api";
import AdminPending from "./AdminPending.vue";

const DEFAULTS: PreferencePayload = {
  theme: "dark",
  density: "standard",
  motion: "full",
  noticePrefs: { inbox: true },
};

const PREFERENCE_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/foray/preference",
    semantics: "按登录者取回本人偏好；不存在时返回一份默认值，而不是 404。前端据此决定显示「已同步」还是「仅本机」。",
  },
  {
    method: "PUT",
    path: "/admin-api/foray/preference",
    params: "body：theme / density / motion / noticePrefs（均可缺省）",
    semantics: "落库本人偏好；服务端按 userId 覆盖写，不接受前端指定 userId。",
  },
];

const form = reactive<PreferencePayload>({ ...DEFAULTS, noticePrefs: { ...DEFAULTS.noticePrefs } });
const source = ref<"server" | "local">("local");
const loading = ref(false);
const saving = ref(false);
const note = ref("");

const DENSITY_OPTIONS = [
  { value: "compact", label: "紧凑", hint: "列表行高更小，一屏多看 3~4 行" },
  { value: "standard", label: "标准", hint: "默认行高，触控与扫描平衡" },
];

const MOTION_OPTIONS = [
  { value: "full", label: "完整", hint: "保留过渡与入场动效" },
  { value: "compact", label: "精简", hint: "只留状态变化，去掉入场" },
  { value: "off", label: "关闭", hint: "等同系统「减少动态效果」" },
];

/**
 * 动效偏好落到 DOM 上：02-visual §4.4 约定读 documentElement 的 data-motion。
 * 样式层目前只按 prefers-reduced-motion 归零时长、还没读这个标记 ——
 * 所以这里只打标，界面上不宣称「已生效」。
 */
function applyMotion(motion: string): void {
  const root = document.documentElement;
  if (motion === "full") {
    root.removeAttribute("data-motion");
    return;
  }
  root.dataset.motion = motion === "off" ? "reduced" : "soft";
}

function apply(payload: PreferencePayload): void {
  form.theme = payload.theme;
  form.density = payload.density;
  form.motion = payload.motion;
  form.noticePrefs = { ...DEFAULTS.noticePrefs, ...payload.noticePrefs };
  applyMotion(form.motion);
}

async function load(): Promise<void> {
  loading.value = true;
  try {
    const { payload, source: where } = await readPreference(DEFAULTS);
    apply(payload);
    source.value = where;
  } finally {
    loading.value = false;
  }
}

async function save(): Promise<void> {
  if (saving.value) return;
  saving.value = true;
  note.value = "";
  try {
    const where = await writePreference({
      theme: form.theme,
      density: form.density,
      motion: form.motion,
      noticePrefs: { ...form.noticePrefs },
    });
    source.value = where;
    applyMotion(form.motion);
    if (where === "server") {
      note.value = `偏好已保存到服务端（${formatStamp(Date.now())}）`;
      ElMessage.success("偏好已保存");
    } else {
      ElMessage.success("已保存到本机（服务端偏好接口未接通）");
    }
  } finally {
    saving.value = false;
  }
}

function reset(): void {
  apply({ ...DEFAULTS, noticePrefs: { ...DEFAULTS.noticePrefs } });
  note.value = "";
}

onMounted(load);
</script>

<template>
  <section class="card pref">
    <header class="row-between pref-head">
      <div class="row">
        <h2 class="module-title">个性化</h2>
        <el-tag v-if="source === 'server'" type="success" size="small" effect="plain" disable-transitions>已接通</el-tag>
        <el-tag v-else type="warning" size="small" effect="plain" disable-transitions>仅本机保存</el-tag>
      </div>
      <span class="t-sub">GET / PUT /foray/preference</span>
    </header>

    <p v-if="source === 'local'" class="t-sm pref-local">
      当前仅保存在本机（浏览器 localStorage 的
      <code class="pref-key">{{ PREFERENCE_STORAGE_KEY }}</code>
      ）：服务端偏好接口尚未接通，换设备或清缓存后不会保留。
    </p>

    <p v-if="loading" class="t-sm">正在读取偏好…</p>

    <div class="pref-body" :aria-busy="saving">
      <div class="pref-row">
        <div class="pref-label">
          <p class="pref-name">主题</p>
          <p class="t-sm">主题层当前只有深色一套变量，浅色需要样式层再下发一份 --c-* 取值。</p>
        </div>
        <el-radio-group v-model="form.theme">
          <el-radio value="dark">深色</el-radio>
          <el-radio value="light" disabled>浅色（待接入）</el-radio>
          <el-radio value="system" disabled>跟随系统（待接入）</el-radio>
        </el-radio-group>
      </div>

      <div class="pref-row">
        <div class="pref-label">
          <p class="pref-name">信息密度</p>
          <p class="t-sm">密度样式将在后续版本生效：本次只记录偏好，不改变界面行高。</p>
        </div>
        <el-radio-group v-model="form.density">
          <el-radio v-for="option in DENSITY_OPTIONS" :key="option.value" :value="option.value">
            {{ option.label }}
          </el-radio>
        </el-radio-group>
      </div>

      <div class="pref-row">
        <div class="pref-label">
          <p class="pref-name">动效偏好</p>
          <p class="t-sm">
            「关闭」等价于系统的「减少动态效果」。偏好会写到
            <code class="pref-key">documentElement.dataset.motion</code>，样式层读取后生效。
          </p>
        </div>
        <el-radio-group v-model="form.motion">
          <el-radio v-for="option in MOTION_OPTIONS" :key="option.value" :value="option.value">
            {{ option.label }}
          </el-radio>
        </el-radio-group>
      </div>

      <div class="pref-row">
        <div class="pref-label">
          <p class="pref-name">通知偏好 · 站内信</p>
          <p class="t-sm">关闭后不再收到站内信推送；审批待办与逾期的系统提醒不受影响。</p>
        </div>
        <el-switch v-model="form.noticePrefs.inbox" active-text="开" inactive-text="关" />
      </div>
    </div>

    <p v-if="note" class="note-ok pref-note">{{ note }}</p>

    <div class="row pref-actions">
      <el-button type="primary" :disabled="saving" :aria-busy="saving" @click="save">
        {{ saving ? "提交中…" : "保存偏好" }}
      </el-button>
      <el-button :disabled="saving" @click="reset">恢复默认</el-button>
      <span class="t-micro">保存成功会提示实际落到哪里（服务端 / 本机），不会统一说成「已同步」。</span>
    </div>

    <AdminPending
      v-if="source === 'local'"
      title="服务端偏好接口未接通"
      description="读不到 /foray/preference 时降级到本机存储，界面顶部已标注；接通后这块说明会自动消失。"
      :apis="PREFERENCE_APIS"
      ready="偏好按账号同步：换设备登录也带着自己的主题、密度、动效与通知开关，标题右侧显示「已接通」。"
    />
  </section>
</template>

<style scoped>
.pref {
  display: grid;
  gap: var(--sp-4);
}

.pref-head {
  align-items: baseline;
}

.pref-local {
  margin: 0;
  line-height: 1.7;
  padding: var(--sp-3) var(--sp-4);
  background: var(--c-warn-bg);
  border: 1px solid var(--c-warn-line);
  border-radius: var(--radius);
  color: var(--c-warn);
}

.pref-key {
  font-family: var(--f-mono);
  font-size: var(--fs-11);
  color: var(--c-ink-2);
  background: var(--c-ink-08);
  border-radius: var(--radius-xs);
  padding: 0 var(--sp-1);
}

.pref-body {
  display: grid;
  gap: var(--sp-4);
}

.pref-row {
  display: grid;
  grid-template-columns: minmax(260px, 1fr) auto;
  align-items: center;
  gap: var(--sp-3) var(--sp-5);
  padding-bottom: var(--sp-4);
  border-bottom: 1px solid var(--c-hidden);
}

.pref-row:last-child {
  padding-bottom: 0;
  border-bottom: none;
}

.pref-label {
  display: grid;
  gap: var(--sp-1);
}

.pref-name {
  margin: 0;
  font-size: var(--fs-13);
  font-weight: 600;
  color: var(--c-text-2);
}

.pref-note {
  margin: 0;
}

.pref-actions {
  gap: var(--sp-3);
}

@media (max-width: 900px) {
  .pref-row {
    grid-template-columns: 1fr;
  }
}
</style>