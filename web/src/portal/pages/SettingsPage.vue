<script setup lang="ts">
/**
 * 设置：账号资料、个性化、安全三个分区。
 *
 * 现在接通的只有「账号资料」（读写 /admin-api/system/user/profile/*）。
 * 个性化与安全里的条目多数还没接口，一律显示为「待接入」而不是给一个点了没反应的按钮。
 */
import EmptyState from "../../shared/ui/EmptyState.vue";
import PanelCard from "../../shared/ui/PanelCard.vue";
</script>

<template>
  <div class="page-stack">
    <PanelCard eyebrow="SETTINGS" tag="01" title="账号资料">
      <EmptyState title="资料编辑正在接入" hint="读接口已经通了，写接口还要补一层校验，接完就在这里编辑。" />
    </PanelCard>
  </div>
</template>
