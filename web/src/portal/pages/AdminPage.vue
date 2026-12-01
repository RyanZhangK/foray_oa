<script setup lang="ts">
/**
 * 管理中心：组织与成员、角色与权限、审批配置、通知发布、操作审计五个分区。
 *
 * 每个分区都各自标注接通状态；没接通的分区不放按钮，只列缺哪几个接口。
 */
import EmptyState from "../../shared/ui/EmptyState.vue";
import PanelCard from "../../shared/ui/PanelCard.vue";
</script>

<template>
  <div class="page-stack">
    <PanelCard eyebrow="ADMIN" tag="01" title="管理中心">
      <EmptyState title="五个分区正在逐个接入" hint="先接组织与成员，再接角色权限与审计。" />
    </PanelCard>
  </div>
</template>
