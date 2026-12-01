<script setup lang="ts">
/**
 * 管理中心 · 审批配置。
 *
 * 这里只有两条**既有**的 Flowable 流程：事项验收、采购批复。
 * 审批人（组长）与适用范围目前是后端常量（流程定义里的 candidateGroups / 变量），
 * 前端没有读取接口，所以「最近实例时间」一律显示「未知」，不编时间。
 */
import AdminPending from "./AdminPending.vue";
import type { PendingApi } from "./api";

interface ApprovalFlow {
  key: string;
  name: string;
  trigger: string;
  approver: string;
  scope: string;
  taskForm: string;
}

const FLOWS: ApprovalFlow[] = [
  {
    key: "foray_task_accept",
    name: "事项验收",
    trigger: "队员把事项置为「待验收」时发起；审批通过 → 已验收，驳回 → 打回进行中并附原因",
    approver: "组长（本组）",
    scope: "本组事项；跨组事项不可验收（1100009001）",
    taskForm: "taskId、验收结论、备注",
  },
  {
    key: "foray_procure_approve",
    name: "采购批复",
    trigger: "采购申请提交后发起；批复通过 → 已批复，驳回 → 已驳回（1100005009 之后不可再改）",
    approver: "组长（本组；跨组只读不参与批复）",
    scope: "本组采购单",
    taskForm: "procurementId、批复意见、金额确认",
  },
];

const CONFIG_APIS: PendingApi[] = [
  {
    method: "GET",
    path: "/admin-api/foray/approval/config",
    semantics:
      "读当前审批配置：每条流程的审批人角色、适用范围（全部组 / 指定组）、是否启用。现在审批人与范围是写死的常量，页面无法确认线上实际值。",
  },
  {
    method: "PUT",
    path: "/admin-api/foray/approval/config",
    params: "body：{ processKey, approverRole, scopeDeptIds?, enabled }",
    permission: "权限码需新增（建议 foray:approval:update），仅站长",
    semantics:
      "改审批人角色 / 适用范围 / 启停。改完必须让 Flowable 的流程定义变量同步生效，否则前端显示「组长审批」而后端仍在等另一个人 —— 这是最容易出现「配置改了不生效」的地方。",
  },
  {
    method: "GET",
    path: "/admin-api/foray/approval/process/list",
    params: "可选 processKey",
    semantics:
      "列已部署的流程定义（key / 名称 / 版本 / 是否挂起）与最近一次实例时间，用来确认「配置真的在用」。没有这个接口，「最近实例」这一列只能是未知。",
  },
];
</script>

<template>
  <section class="card sec">
    <header class="row-between sec-head">
      <div class="row">
        <h2 class="module-title">审批配置</h2>
        <el-tag size="small" type="info" effect="plain" disable-transitions>只读</el-tag>
        <el-tag size="small" type="warning" effect="plain" disable-transitions>写操作待接入</el-tag>
      </div>
      <span class="t-sub">Flowable 流程定义：2 条</span>
    </header>

    <el-alert
      type="warning"
      :closable="false"
      show-icon
      title="审批人角色与适用范围来自流程定义常量，不是从服务端读到的"
      description="所以下面的表能告诉你「设计上谁审批」，但不能告诉你「线上此刻谁在审批」。要确认后者需要 GET /foray/approval/process/list。"
    />

    <div class="sec-block">
      <p class="sec-title">既有流程</p>
      <div class="flow-list">
        <article v-for="flow in FLOWS" :key="flow.key" class="flow-card">
          <div class="row-between">
            <span class="t-name">{{ flow.name }}</span>
            <code class="flow-key t-mono">{{ flow.key }}</code>
          </div>
          <dl class="flow-meta">
            <dt>触发条件</dt>
            <dd>{{ flow.trigger }}</dd>
            <dt>审批人角色</dt>
            <dd>{{ flow.approver }}</dd>
            <dt>适用范围</dt>
            <dd>{{ flow.scope }}</dd>
            <dt>任务表单字段</dt>
            <dd>{{ flow.taskForm }}</dd>
            <dt>最近实例</dt>
            <dd class="muted">未知（缺 /foray/approval/process/list）</dd>
          </dl>
        </article>
      </div>
    </div>

    <div class="sec-block">
      <div class="row-between">
        <p class="sec-title">修改审批人</p>
        <el-tooltip content="待接入：需要 PUT /foray/approval/config" placement="top">
          <span class="pending-action" tabindex="0">
            <el-button disabled>修改审批人 / 适用范围</el-button>
          </span>
        </el-tooltip>
      </div>
      <AdminPending
        title="审批配置没有读写接口"
        description="两条流程的审批人角色、适用范围、启停都无法在前端调整。改动审批人必须先有配置接口，且服务端要保证流程定义变量同步更新。"
        :apis="CONFIG_APIS"
        ready="这里出现每条流程的「审批人角色」下拉、适用范围组多选、启用开关，保存后立即生效并写一条审计；「最近实例」列填真实时间。"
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

.flow-list {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: var(--sp-3);
}

.flow-card {
  display: grid;
  gap: var(--sp-2);
  padding: var(--sp-3);
  background: var(--c-paper);
  border: 1px solid var(--c-hidden);
  border-radius: var(--radius);
}

.flow-key {
  font-family: var(--f-mono);
  font-size: var(--fs-11);
  color: var(--c-text-3);
  padding: var(--sp-1) var(--sp-2);
  background: var(--c-surface);
  border-radius: var(--radius-xs);
}

.flow-meta {
  display: grid;
  grid-template-columns: 84px minmax(0, 1fr);
  gap: var(--sp-1) var(--sp-2);
  margin: 0;
}

.flow-meta dt {
  font-size: var(--fs-11);
  color: var(--c-text-4);
}

.flow-meta dd {
  margin: 0;
  font-size: var(--fs-12);
  line-height: 1.6;
  color: var(--c-text-2);
}

.pending-action {
  display: inline-flex;
  border-radius: var(--radius);
}

.pending-action:focus-visible {
  outline: var(--focus-ring) solid var(--c-primary-text);
  outline-offset: var(--focus-offset);
}
</style>