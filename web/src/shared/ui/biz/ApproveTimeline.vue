<script setup lang="ts">
import { ref, watch } from "vue";

import { forayGet, formatStamp } from "../../api/foray";
import { approveResultLabel, approveResultTag, asArray, errText, type ApproveLog } from "./models";

/**
 * 采购审批时间线。
 *
 * <p>`operatorName` / `operateTime` 后端正在补字段，没到之前不能伪造一个时间：
 * 缺哪个就写「时间待接通」/「操作人待接通」，同时保持 result + comment 可用。
 */
const props = defineProps<{
  procurementId: number | null;
  /** 批复动作完成后父页面自增，触发重新拉取。 */
  version?: number;
}>();

const logs = ref<ApproveLog[]>([]);
const error = ref("");
const loading = ref(false);
let seq = 0;

async function load(): Promise<void> {
  const id = props.procurementId;
  if (!id) {
    logs.value = [];
    error.value = "";
    return;
  }
  const mine = ++seq;
  loading.value = true;
  error.value = "";
  try {
    // 后端参数名正在统一：审批记录接口当前读 `id`，需求文档写的是 `procurementId`，两个都带上。
    const data = await forayGet<ApproveLog[]>(
      `/procurement/approve-logs?id=${id}&procurementId=${id}`
    );
    if (mine !== seq) return;
      logs.value = asArray<ApproveLog>(data);
  } catch (caught) {
    if (mine !== seq) return;
    logs.value = [];
    error.value = errText(caught);
  } finally {
    if (mine === seq) loading.value = false;
  }
}

watch(() => [props.procurementId, props.version ?? 0] as const, load, { immediate: true });

function timeText(log: ApproveLog): string {
  return typeof log.operateTime === "number" ? formatStamp(log.operateTime) : "时间待接通";
}

function operatorText(log: ApproveLog): string {
  return log.operatorName ? log.operatorName : "操作人待接通";
}
</script>

<template>
  <div class="approve-timeline" v-loading="loading">
    <p v-if="error" class="note-err">审批记录没取到：{{ error }}</p>
    <p v-else-if="!loading && logs.length === 0" class="t-sm muted">
      这一单还没有审批记录，或者审批流程还没走到批复节点。
    </p>
    <el-timeline v-else>
      <el-timeline-item
        v-for="(log, index) in logs"
        :key="log.id ?? index"
        :type="approveResultTag(log.result)"
        :timestamp="timeText(log)"
        placement="top"
      >
        <div class="log-head">
          <el-tag :type="approveResultTag(log.result)" size="small" effect="plain">
            {{ approveResultLabel(log) }}
          </el-tag>
          <el-tag v-if="log.pending" type="warning" size="small" effect="plain">处理中</el-tag>
          <span class="t-sm">{{ operatorText(log) }}</span>
        </div>
        <p class="log-comment">{{ log.comment || "没有填写审批意见" }}</p>
      </el-timeline-item>
    </el-timeline>
  </div>
</template>

<style scoped>
.log-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-2);
}

.log-comment {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-13);
  line-height: 1.6;
  color: var(--c-text-2);
  white-space: pre-wrap;
  word-break: break-word;
}

.approve-timeline {
  min-height: var(--sp-7);
}
</style>