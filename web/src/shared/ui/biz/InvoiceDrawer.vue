<script setup lang="ts">
import { computed, ref, watch } from "vue";

import { forayGet, formatAmount } from "../../api/foray";
import PendingNotice from "./PendingNotice.vue";
import { asArray, errText, type InvoiceListPayload, type InvoiceRow } from "./models";

/**
 * 采购发票抽屉。
 *
 * <p>`/foray/procurement/invoice/*` 由另一条线新建，目前还没落到控制器上，
 * 所以这里只做一件事：探一次列表接口。通了就按服务端形状列出（含合计与张数），
 * 没通就只展示接口清单 —— 不渲染上传按钮：上传入口要先确认
 * 「文件接口 + invoice/save 元数据」的组合，猜一个地址做按钮等于点了没反应。
 */
const props = defineProps<{
  modelValue: boolean;
  procurementId: number | null;
  procurementName?: string;
}>();

const emit = defineEmits<{ "update:modelValue": [boolean] }>();

const NEEDED = [
  "GET /foray/procurement/invoice/list?procurementId= 列出采购单发票（返回 list + totalAmount + count）",
  "POST /foray/procurement/invoice/save 登记发票（invoiceNo / amount / issuedDate / fileId / remark）",
  "DELETE /foray/procurement/invoice/delete?id= 删除发票记录",
  "文件上传接口（返回 fileId 才能填 InvoiceSaveReqVO.fileId；当前没有 /foray/file/* 控制器）",
  "GET /foray/procurement/get 的 invoiceFileIds / invoiceDone 返回真实绑定关系"
];

const open = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit("update:modelValue", value)
});

const rows = ref<InvoiceRow[]>([]);
const totalAmount = ref<number | string | null>(null);
const count = ref<number | null>(null);
const ready = ref(false);
const loading = ref(false);
const error = ref("");
let seq = 0;

async function load(): Promise<void> {
  const id = props.procurementId;
  if (!id) return;
  const mine = ++seq;
  loading.value = true;
  error.value = "";
  rows.value = [];
  ready.value = false;
  try {
    const data = await forayGet<InvoiceListPayload | InvoiceRow[]>(
      `/procurement/invoice/list?procurementId=${id}`
    );
    if (mine !== seq) return;
    if (Array.isArray(data)) {
      rows.value = data;
      totalAmount.value = null;
      count.value = data.length;
    } else {
      rows.value = asArray<InvoiceRow>(data.list);
      totalAmount.value = data.totalAmount ?? null;
      count.value = data.count ?? rows.value.length;
    }
    ready.value = true;
  } catch (caught) {
    if (mine !== seq) return;
    // 404 是「接口还没上线」，不算故障，用待接入说明表达；
    // 其余错误可能是权限或参数问题，原样透出后端 msg。
    error.value = errText(caught);
  } finally {
    if (mine === seq) loading.value = false;
  }
}

watch(
  () => [props.modelValue, props.procurementId] as const,
  ([visible, id]) => {
    if (visible && id) void load();
  },
  { immediate: true }
);

function fileHref(row: InvoiceRow): string {
  return row.fileId ? `/admin-api/infra/file/${row.fileId}/get` : "";
}

function issuedText(row: InvoiceRow): string {
  if (!row.issuedDate) return "开票日期待接通";
  if (Array.isArray(row.issuedDate) && row.issuedDate.length === 3) {
    const [year, month, day] = row.issuedDate;
    return `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`;
  }
  return String(row.issuedDate);
}

const missingEndpoint = computed(() => error.value.includes("404") || error.value.includes("请求地址不存在"));
</script>

<template>
  <el-drawer v-model="open" :size="'min(480px, 92vw)'" title="发票" :append-to-body="true">
    <div class="invoice-body" v-loading="loading">
      <p class="t-sm muted">
        采购单：{{ procurementName || `#${procurementId ?? "—"}` }} · 发票是否已开以
        <code>GET /foray/procurement/get</code> 返回的 <code>invoiceDone</code> 为准，本抽屉不自己改这个状态。
      </p>

      <PendingNotice
        v-if="!loading && !ready"
        :title="missingEndpoint ? '发票接口尚未接入，这一块目前只有界面' : '发票列表没取到'"
        :items="missingEndpoint ? NEEDED : [error]"
        :note="missingEndpoint ? '接口上线后这里会自动切成发票列表，不需要改页面结构。' : '可能是权限或参数问题，检查后重试。'"
      />

      <template v-else-if="ready">
        <div class="row-between">
          <span class="t-sm">共 {{ count ?? rows.length }} 张</span>
          <span class="t-sm">
            合计金额 {{ formatAmount(totalAmount) }}
            <span class="t-micro muted">（服务端求和）</span>
          </span>
        </div>

        <p v-if="rows.length === 0" class="t-sm muted">这张采购单还没有发票记录。</p>
        <ul v-else class="invoice-list">
          <li v-for="(row, index) in rows" :key="row.id ?? index" class="invoice-item">
            <div class="invoice-main">
              <span class="invoice-no">
                <a v-if="fileHref(row)" :href="fileHref(row)" target="_blank" rel="noopener">
                  {{ row.invoiceNo || `发票 #${row.id ?? index + 1}` }}
                </a>
                <template v-else>{{ row.invoiceNo || `发票 #${row.id ?? index + 1}` }}</template>
              </span>
              <span class="t-micro muted">{{ issuedText(row) }}</span>
            </div>
            <div class="invoice-side">
              <span class="t-num">{{ formatAmount(row.amount) }}</span>
              <span class="t-micro muted">{{ row.remark || "无备注" }}</span>
            </div>
          </li>
        </ul>

        <PendingNotice
          title="登记 / 删除入口等接口确认后开放"
          :items="NEEDED.slice(1, 4)"
          note="现在只读：没有上传按钮，避免出现点了没有任何反馈的入口。"
        />
      </template>
    </div>
  </el-drawer>
</template>

<style scoped>
.invoice-body {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-height: var(--sp-9);
}

.invoice-list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.invoice-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border: 1px solid var(--c-hairline);
  border-radius: var(--radius-sm);
  background: var(--c-surface);
}

.invoice-main,
.invoice-side {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  min-width: 0;
}

.invoice-side {
  align-items: flex-end;
  text-align: right;
}

.invoice-no {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-13);
  color: var(--c-ink);
}

.invoice-no a {
  color: var(--c-primary-text);
}

:deep(.el-drawer__body) {
  padding: var(--sp-4) var(--sp-4) var(--sp-6);
}

:deep(.el-drawer__header) {
  margin-bottom: 0;
  padding: var(--sp-4);
}
</style>